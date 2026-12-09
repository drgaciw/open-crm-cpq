package com.opencrm.common.event;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for KafkaTopics constants.
 */
@DisplayName("KafkaTopics Constants")
class KafkaTopicsTest {

    @Test
    @DisplayName("all topic constants should start with cpq.")
    void allTopicConstantsShouldStartWithCpq() throws IllegalAccessException {
        Field[] fields = KafkaTopics.class.getDeclaredFields();
        int topicCount = 0;
        for (Field field : fields) {
            int modifiers = field.getModifiers();
            if (Modifier.isPublic(modifiers) && Modifier.isStatic(modifiers) && Modifier.isFinal(modifiers) && field.getType() == String.class) {
                String value = (String) field.get(null);
                assertTrue(value.startsWith("cpq."), "Topic constant " + field.getName() + " does not start with 'cpq.': " + value);
                topicCount++;
            }
        }
        assertTrue(topicCount > 0, "No topic constants found");
    }

    @Test
    @DisplayName("published-language topics are defined for cross-service contracts")
    void publishedLanguageTopicsAreDefined() {
        assertThat(KafkaTopics.QUOTE_STATUS_ACCEPTED).isEqualTo("cpq.quote.status.accepted");
        assertThat(KafkaTopics.QUOTE_EXPIRED).isEqualTo("cpq.quote.expired");
        assertThat(KafkaTopics.QUOTE_LINE_ADDED).isEqualTo("cpq.quote.line.added");
        assertThat(KafkaTopics.QUOTE_PRICED).isEqualTo("cpq.quote.priced");
        assertThat(KafkaTopics.QUOTE_REVISED).isEqualTo("cpq.quote.revised");
        assertThat(KafkaTopics.PRICE_CALCULATED).isEqualTo("cpq.price.calculated");
        assertThat(KafkaTopics.DISCOUNT_APPROVAL_REQUIRED).isEqualTo("cpq.discount.approval.required");
        assertThat(KafkaTopics.PRODUCT_STATUS_RETIRED).isEqualTo("cpq.product.status.retired");
        assertThat(KafkaTopics.SUBSCRIPTION_RENEWAL_ELIGIBLE).isEqualTo("cpq.subscription.renewal.eligible");
        assertThat(KafkaTopics.CONFIGURATION_COMMITTED).isEqualTo("cpq.configuration.committed");
        assertThat(KafkaTopics.BUNDLE_STRUCTURE_CHANGED).isEqualTo("cpq.product.bundle.structure.changed");
        assertThat(KafkaTopics.RULE_SET_PUBLISHED).isEqualTo("cpq.pricing.ruleset.published");
        assertThat(KafkaTopics.CONTRACT_EXECUTED).isEqualTo("cpq.contract.executed");
        assertThat(KafkaTopics.CONFIGURATION_OPTION_SELECTED).isEqualTo("cpq.configuration.option.selected");
        assertThat(KafkaTopics.SUBSCRIPTION_ACTIVATED).isEqualTo("cpq.subscription.activated");
        assertThat(KafkaTopics.ORDER_SUBMITTED).isEqualTo("cpq.order.submitted");
        assertThat(KafkaTopics.ORDER_SUBMISSION_REJECTED).isEqualTo("cpq.order.submission.rejected");
        assertThat(KafkaTopics.ORDER_CANCELLED).isEqualTo("cpq.order.cancelled");
        assertThat(KafkaTopics.ORDER_CANCELLATION_REJECTED).isEqualTo("cpq.order.cancellation.rejected");
        assertThat(KafkaTopics.ORDER_COMMAND_SUBMIT).isEqualTo("cpq.order.command.submit");
        assertThat(KafkaTopics.ORDER_COMMAND_CANCEL).isEqualTo("cpq.order.command.cancel");
        assertThat(KafkaTopics.USAGE_INGESTED).isEqualTo("cpq.contract.usage.ingested");
        assertThat(KafkaTopics.USAGE_RATED).isEqualTo("cpq.contract.usage.rated");
        assertThat(KafkaTopics.DEAL_REGISTERED).isEqualTo("cpq.crm.deal.registered");
        assertThat(KafkaTopics.REGISTRATION_APPROVED).isEqualTo("cpq.crm.registration.approved");
    }
}
