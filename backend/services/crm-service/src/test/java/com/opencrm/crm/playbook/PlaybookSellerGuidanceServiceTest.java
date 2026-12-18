package com.opencrm.crm.playbook;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.crm.playbook.PlaybookSellerGuidanceDtos.MissingFactInput;
import com.opencrm.crm.playbook.PlaybookSellerGuidanceDtos.MissingFactStatus;
import com.opencrm.crm.playbook.PlaybookSellerGuidanceDtos.PlaybookQuestionRecommendation;
import com.opencrm.crm.playbook.PlaybookSellerGuidanceDtos.PlaybookQuestionRecommendationRequest;
import com.opencrm.crm.playbook.PlaybookSellerGuidanceDtos.RecordSellerPlaybookResponseRequest;
import com.opencrm.crm.playbook.PlaybookSellerGuidanceDtos.SellerPlaybookResponseRecord;
import com.opencrm.crm.playbook.PlaybookSellerGuidanceDtos.SellerResponseOutcome;
import com.opencrm.security.test.TestCallers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@Tag("unit")
@DisplayName("DRG-486: PlaybookSellerGuidanceService unit & stage/tenant boundary tests")
class PlaybookSellerGuidanceServiceTest {

    private static final String TENANT_A = "tenant-pb-a";
    private static final String TENANT_B = "tenant-pb-b";
    private static final Instant NOW = Instant.parse("2026-12-13T12:00:00Z");

    @Mock
    private PlaybookRepository playbookRepository;
    @Mock
    private PlaybookStepRepository playbookStepRepository;

    private PlaybookSellerGuidanceService service;

    @BeforeEach
    void setUp() {
        service = new PlaybookSellerGuidanceService(
                playbookRepository, playbookStepRepository, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @AfterEach
    void tearDown() {
        TestCallers.clear();
    }

    @Test
    @DisplayName("skips confirmed questions, respects stage boundaries, and rejects cross-stage question responses")
    void skipsConfirmedQuestionsAndEnforcesStageBoundary() {
        TestCallers.signInUserInTenant("seller-1", TENANT_A, null, "CPQ.User");

        Playbook playbook = Playbook.builder().id(5L).name("Discovery Playbook").definitionVersion(2).build();
        PlaybookStep q1 = step(51L, PlaybookStage.QUALIFICATION, 0, 510L, "Confirm economic buyer / purchase authority");
        PlaybookStep q2 = step(52L, PlaybookStage.QUALIFICATION, 1, 520L, "Confirm budget and expected close date");
        PlaybookStep otherStage = step(59L, PlaybookStage.NEGOTIATION, 0, 590L, "Final redlines signed off?");

        when(playbookRepository.findActiveById(5L)).thenReturn(Optional.of(playbook));
        when(playbookStepRepository.findActiveForStage(5L, PlaybookStage.QUALIFICATION))
                .thenReturn(List.of(q1, q2, otherStage));

        // First recommendation picks buyer authority question (510L)
        PlaybookQuestionRecommendation first = service.recommendNextQuestion(
                new PlaybookQuestionRecommendationRequest(
                        5L, 77L, 1L, "QUALIFICATION",
                        List.of(
                                new MissingFactInput("PURCHASE_AUTHORITY_BUYING_ROLE", MissingFactStatus.MISSING_EVIDENCE, 1),
                                new MissingFactInput("COMMERCIAL_VALUE_OR_CLOSE_DATE", MissingFactStatus.MISSING_EVIDENCE, 2)),
                        Set.of()));
        assertThat(first.questionId()).isEqualTo(510L);
        assertThat(first.playbookVersion()).isEqualTo(2);

        // Recording DEFERRED keeps fact MISSING_EVIDENCE and does NOT close out the question
        SellerPlaybookResponseRecord deferred = service.recordSellerResponse(
                new RecordSellerPlaybookResponseRequest(
                        5L, 77L, 1L, "QUALIFICATION", 51L, 510L,
                        "PURCHASE_AUTHORITY_BUYING_ROLE", SellerResponseOutcome.DEFERRED, "Ask on Thursday call"));
        assertThat(deferred.resultingEvidenceStatus()).isEqualTo(MissingFactStatus.MISSING_EVIDENCE);
        assertThat(deferred.negativeObservationRecorded()).isFalse();
        assertThat(deferred.stageChanged()).isFalse();

        // Recording CONFIRMED_FACT advances next question to budget/close date (520L)
        service.recordSellerResponse(
                new RecordSellerPlaybookResponseRequest(
                        5L, 77L, 1L, "QUALIFICATION", 51L, 510L,
                        "PURCHASE_AUTHORITY_BUYING_ROLE", SellerResponseOutcome.CONFIRMED_FACT, "CFO confirmed"));

        PlaybookQuestionRecommendation next = service.recommendNextQuestion(
                new PlaybookQuestionRecommendationRequest(
                        5L, 77L, 1L, "QUALIFICATION",
                        List.of(new MissingFactInput("COMMERCIAL_VALUE_OR_CLOSE_DATE", MissingFactStatus.MISSING_EVIDENCE, 1)),
                        Set.of()));
        assertThat(next.questionId()).isEqualTo(520L);
        assertThat(next.targetedMissingFactCode()).isEqualTo("COMMERCIAL_VALUE_OR_CLOSE_DATE");

        // Attempting to answer a NEGOTIATION step while opportunity is in QUALIFICATION fails 422
        assertThatThrownBy(() -> service.recordSellerResponse(
                new RecordSellerPlaybookResponseRequest(
                        5L, 77L, 1L, "QUALIFICATION", 59L, 590L,
                        "ACCEPTED_QUOTE", SellerResponseOutcome.CONFIRMED_FACT, "Wrong stage")))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo(PlaybookSellerGuidanceService.ERR_QUESTION_NOT_PERMITTED_FOR_STAGE);
                });

        // Tenant isolation: Tenant B cannot see Tenant A responses
        assertThat(service.listSellerResponsesForRevision(77L, 1L)).hasSize(2);
        TestCallers.signInUserInTenant("seller-b", TENANT_B, null, "CPQ.User");
        assertThat(service.listSellerResponses(77L)).isEmpty();
    }

    @Test
    @DisplayName("fails closed on anonymous user, missing tenant, and generic system actor")
    void enforcesAuthTenantAndHumanActor() {
        assertThatThrownBy(() -> service.recommendNextQuestion(
                new PlaybookQuestionRecommendationRequest(5L, 77L, 1L, "QUALIFICATION", List.of(), Set.of())))
                .isInstanceOfSatisfying(BusinessException.class, ex ->
                        assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED));

        Jwt systemJwt = Jwt.withTokenValue("tok-sys")
                .header("alg", "RS256")
                .subject("system")
                .claim("oid", "system")
                .claim("tid", TENANT_A)
                .issuedAt(NOW)
                .expiresAt(NOW.plusSeconds(600))
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(systemJwt, List.of(), "system"));
        assertThatThrownBy(() -> service.recordSellerResponse(
                new RecordSellerPlaybookResponseRequest(
                        5L, 77L, 1L, "QUALIFICATION", 51L, 510L,
                        "PURCHASE_AUTHORITY_BUYING_ROLE", SellerResponseOutcome.CONFIRMED_FACT, "auto")))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(ex.getErrorCode()).isEqualTo(PlaybookSellerGuidanceService.ERR_ACTOR_REQUIRED);
                });
    }

    private static PlaybookStep step(Long stepId, PlaybookStage stage, int sortOrder, Long questionId, String prompt) {
        PlaybookStep step = PlaybookStep.builder()
                .id(stepId)
                .stage(stage)
                .sortOrder(sortOrder)
                .build();
        step.addQuestion(PlaybookQuestion.builder()
                .id(questionId)
                .prompt(prompt)
                .sortOrder(0)
                .build());
        return step;
    }
}
