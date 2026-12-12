package com.opencrm.crm.activity;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.crm.activity.ContactAutoCaptureService.AutoCaptureCounts;
import com.opencrm.crm.activity.MailboxConnectionService.MailboxConnectionRecord;
import com.opencrm.crm.activity.MailboxDtos.MailboxProvider;
import com.opencrm.crm.activity.MailboxDtos.MailboxStatus;
import com.opencrm.crm.activity.MailboxDtos.MailboxSyncRequest;
import com.opencrm.crm.activity.MailboxDtos.MailboxSyncResponse;
import com.opencrm.crm.activity.MailboxDtos.ParticipantInput;
import com.opencrm.crm.api.ContactCapturePort;
import com.opencrm.crm.api.ContactConsentPort;
import com.opencrm.crm.api.ContactSuppressionPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@Tag("unit")
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("DRG-521 & DRG-522 MailboxSyncService & ContactAutoCaptureService unit tests")
class MailboxSyncAndAutoCaptureServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-09T14:00:00Z");

    @Mock
    private JdbcTemplate jdbcTemplate;
    @Mock
    private MailboxConnectionService connectionService;
    @Mock
    private MailboxTokenEncryptor tokenEncryptor;
    @Mock
    private ActivityRepository activityRepository;
    @Mock
    private ContactConsentPort contactConsentPort;
    @Mock
    private ContactSuppressionPort suppressionPort;
    @Mock
    private ContactCapturePort contactCapturePort;

    private ContactAutoCaptureService autoCaptureService;
    private MailboxSyncService syncService;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        autoCaptureService = new ContactAutoCaptureService(
                jdbcTemplate, connectionService, suppressionPort, contactCapturePort, clock);
        syncService = new MailboxSyncService(
                jdbcTemplate, connectionService, tokenEncryptor, activityRepository,
                contactConsentPort, suppressionPort, autoCaptureService, clock);
    }

    @Test
    void leastPrivilegeScopeValidationAcceptsReadOnlyAndRejectsWriteOrWildcard() {
        assertThat(MailboxConnectionService.validateLeastPrivilegeScopes(
                MailboxProvider.GOOGLE, List.of("gmail.readonly", "calendar.readonly")))
                .containsExactly("gmail.readonly", "calendar.readonly");
        assertThat(MailboxConnectionService.validateLeastPrivilegeScopes(
                MailboxProvider.MICROSOFT, List.of("Mail.Read", "Calendars.Read")))
                .containsExactly("Mail.Read", "Calendars.Read");

        for (String bad : List.of("mail.send", "gmail.modify", "full_access", "*")) {
            assertThatThrownBy(() -> MailboxConnectionService.validateLeastPrivilegeScopes(
                    MailboxProvider.GOOGLE, List.of("gmail.readonly", bad)))
                    .isInstanceOf(BusinessException.class)
                    .satisfies(ex -> {
                        BusinessException be = (BusinessException) ex;
                        assertThat(be.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                        assertThat(be.getErrorCode()).isEqualTo("INVALID_OAUTH_SCOPE");
                    });
        }
    }

    @Test
    void activityMapperRedactsUnsharedIngestedBodyForOtherUsersOnly() {
        Activity email = Activity.builder()
                .id(1L)
                .type(ActivityType.EMAIL)
                .subject("Renewal pricing")
                .body("Confidential body")
                .ownerUserId("owner-1")
                .bodyShared(false)
                .emailThreadRef("thr-1")
                .occurredAt(NOW)
                .build();

        ActivityDto otherView = ActivityMapper.toDtoForViewer(email, "colleague-2");
        assertThat(otherView.getBody()).isNull();
        assertThat(otherView.getSubject()).isEqualTo("Renewal pricing");
        assertThat(otherView.getEmailThreadRef()).isEqualTo("thr-1");
        assertThat(otherView.isBodyShared()).isFalse();

        ActivityDto ownerView = ActivityMapper.toDtoForViewer(email, "owner-1");
        assertThat(ownerView.getBody()).isEqualTo("Confidential body");

        email.setBodyShared(true);
        assertThat(ActivityMapper.toDtoForViewer(email, "colleague-2").getBody()).isEqualTo("Confidential body");
    }

    @Test
    void syncRefusesDisconnectedAndPrematureThrottledRetryAndPersistsThrottleState() {
        MailboxConnectionRecord disconnected = connection(MailboxStatus.DISCONNECTED, "cur-1", null, false);
        when(connectionService.loadOwnedConnection("tenant-a", "user-1", 10L)).thenReturn(disconnected);

        assertThatThrownBy(() -> syncService.sync("tenant-a", "user-1", 10L, null))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo("MAILBOX_DISCONNECTED");

        MailboxConnectionRecord alreadyThrottled = connection(
                MailboxStatus.THROTTLED, "cur-1", NOW.plusSeconds(120), false);
        when(connectionService.loadOwnedConnection("tenant-a", "user-1", 10L)).thenReturn(alreadyThrottled);
        when(tokenEncryptor.decrypt("enc-access")).thenReturn("plain-access");

        assertThatThrownBy(() -> syncService.sync("tenant-a", "user-1", 10L, null))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                    assertThat(be.getErrorCode()).isEqualTo("MAILBOX_THROTTLED");
                });

        MailboxConnectionRecord connected = connection(MailboxStatus.CONNECTED, "cur-1", null, false);
        when(connectionService.loadOwnedConnection("tenant-a", "user-1", 10L)).thenReturn(connected);
        Instant retryAt = NOW.plusSeconds(300);
        MailboxSyncResponse throttled = syncService.sync(
                "tenant-a", "user-1", 10L,
                new MailboxSyncRequest(List.of(), "cur-2", retryAt, "429 quota exceeded"));

        assertThat(throttled.status()).isEqualTo("THROTTLED");
        assertThat(throttled.syncCursor()).isEqualTo("cur-1");
        assertThat(throttled.retryAfter()).isEqualTo(retryAt);
        assertThat(throttled.lastError()).isEqualTo("429 quota exceeded");
    }

    @Test
    void shareActivityBodyRefusesNonOwnerWith403() {
        Activity email = Activity.builder()
                .id(55L)
                .type(ActivityType.EMAIL)
                .ownerUserId("owner-1")
                .mailboxConnectionId(10L)
                .bodyShared(false)
                .build();
        when(activityRepository.findByIdAndDeletedFalse(55L)).thenReturn(Optional.of(email));
        when(jdbcTemplate.queryForObject(contains("mailbox_connections"), eq(Boolean.class), eq(10L), eq("tenant-a")))
                .thenReturn(true);

        assertThatThrownBy(() -> syncService.shareActivityBody("tenant-a", "other-user", 55L))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(be.getErrorCode()).isEqualTo("ACTIVITY_SHARE_FORBIDDEN");
                });
        verify(activityRepository, never()).save(any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void autoCaptureSkipsSuppressedGuardsFreeMailAndRespectsAutoCreateFlag() {
        when(suppressionPort.isEmailSuppressed("tenant-a", "blocked@acme.example")).thenReturn(true);
        when(suppressionPort.isEmailSuppressed("tenant-a", "friend@gmail.com")).thenReturn(false);
        when(suppressionPort.isEmailSuppressed("tenant-a", "new.buyer@acme.example")).thenReturn(false);
        when(jdbcTemplate.query(contains("FROM contacts"), any(RowMapper.class), anyString())).thenReturn(List.of());
        when(jdbcTemplate.query(contains("FROM organizations"), any(RowMapper.class), eq("acme.example")))
                .thenReturn(List.of(42L));
        when(jdbcTemplate.update(contains("INSERT INTO contact_capture_suggestions"),
                any(), any(), any(), any(), any(), any(), any(), any(), any())).thenReturn(1);

        List<ParticipantInput> participants = List.of(
                new ParticipantInput("blocked@acme.example", "Suppressed Person"),
                new ParticipantInput("friend@gmail.com", "Personal Friend"),
                new ParticipantInput("new.buyer@acme.example", "New Buyer")
        );

        // Default autoCreate = false -> suggestions only, zero auto-created contacts
        AutoCaptureCounts defaultCounts = autoCaptureService.processUnknownParticipants(
                "tenant-a", "user-1", 10L, false, "EMAIL", "thr-99", participants);

        assertThat(defaultCounts.suppressedSkipped()).isEqualTo(1);
        assertThat(defaultCounts.suggestionsCreated()).isEqualTo(2);
        assertThat(defaultCounts.contactsAutoCreated()).isEqualTo(0);
        verifyNoInteractions(contactCapturePort);
        // Free-mail participant MUST have null inferredDomain & null inferredOrganizationId
        verify(jdbcTemplate).update(
                contains("INSERT INTO contact_capture_suggestions"),
                eq("tenant-a"), eq(10L), eq("friend@gmail.com"), eq("Personal Friend"),
                isNull(), isNull(), eq("EMAIL"), eq("thr-99"), any());

        // Opt-in autoCreate = true -> creates contacts (still skipping suppressed & never inferring org for gmail.com)
        when(contactCapturePort.createCapturedContact(any(), any(), any(), any(), any())).thenReturn(100L, 101L);
        AutoCaptureCounts optInCounts = autoCaptureService.processUnknownParticipants(
                "tenant-a", "user-1", 10L, true, "EMAIL", "thr-100", participants);

        assertThat(optInCounts.suppressedSkipped()).isEqualTo(1);
        assertThat(optInCounts.contactsAutoCreated()).isEqualTo(2);
        verify(contactCapturePort).createCapturedContact("Personal", "Friend", "friend@gmail.com", null, "user-1");
        verify(contactCapturePort).createCapturedContact("New", "Buyer", "new.buyer@acme.example", 42L, "user-1");
    }

    private static MailboxConnectionRecord connection(
            MailboxStatus status,
            String cursor,
            Instant retryAfter,
            boolean autoCreate) {
        return new MailboxConnectionRecord(
                10L, "tenant-a", "user-1", MailboxProvider.GOOGLE, "seller@company.example",
                "gmail.readonly,calendar.readonly", "enc-access", "enc-refresh",
                NOW.plusSeconds(3600), cursor, retryAfter, null, null, autoCreate, status, NOW, NOW);
    }
}
