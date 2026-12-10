package com.opencrm.approval.amendment;

import com.opencrm.approval.repository.ApprovalRequestRepository;
import com.opencrm.approval.service.ApprovalDecisionEventPublisher;
import com.opencrm.approval.service.ApprovalHistoryRecorder;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.security.CurrentActor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * DRG-1000 (DRG-560 F-4). An amendment approve or reject must publish its outbox event and write approval history in
 * the same transaction. The Spring-wired service must therefore refuse to start without the decision publisher and
 * the history recorder, instead of quietly deciding amendments with no audit trail (fail closed).
 */
@DisplayName("DRG-1000 AmendmentApprovalService decision wiring fails closed")
class AmendmentApprovalDecisionWiringTest {

    private final ApplicationContextRunner base = new ApplicationContextRunner()
            .withBean(ApprovalRequestRepository.class, () -> mock(ApprovalRequestRepository.class))
            .withBean(CurrentActor.class, () -> new CurrentActor("service:approval-routing", false))
            .withBean(AmendmentQuoteFactsSource.class, () -> mock(AmendmentQuoteFactsSource.class))
            .withBean(AmendmentApprovalService.class);

    @Test
    @DisplayName("starts when the decision publisher and the history recorder are present")
    void startsWithPublisherAndRecorder() {
        base.withBean(ApprovalDecisionEventPublisher.class,
                        () -> new ApprovalDecisionEventPublisher(mock(OutboxEventPublisher.class)))
                .withBean(ApprovalHistoryRecorder.class, () -> mock(ApprovalHistoryRecorder.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(AmendmentApprovalService.class);
                });
    }

    @Test
    @DisplayName("refuses to start without the decision outbox publisher")
    void failsWithoutDecisionPublisher() {
        base.withBean(ApprovalHistoryRecorder.class, () -> mock(ApprovalHistoryRecorder.class))
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .rootCause()
                            .isInstanceOf(NoSuchBeanDefinitionException.class)
                            .hasMessageContaining(ApprovalDecisionEventPublisher.class.getName());
                });
    }

    @Test
    @DisplayName("refuses to start without the approval history recorder")
    void failsWithoutHistoryRecorder() {
        base.withBean(ApprovalDecisionEventPublisher.class,
                        () -> new ApprovalDecisionEventPublisher(mock(OutboxEventPublisher.class)))
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .rootCause()
                            .isInstanceOf(NoSuchBeanDefinitionException.class)
                            .hasMessageContaining(ApprovalHistoryRecorder.class.getName());
                });
    }
}
