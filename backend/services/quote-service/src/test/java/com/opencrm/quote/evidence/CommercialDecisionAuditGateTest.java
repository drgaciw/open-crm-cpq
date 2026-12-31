package com.opencrm.quote.evidence;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("unit")
@DisplayName("DRG-612 commercial-decision audit API stays default-off")
class CommercialDecisionAuditGateTest {

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @Import(CommercialDecisionAuditController.class)
    static class Config {
        @Bean
        CommercialDecisionAuditService service() {
            return mock(CommercialDecisionAuditService.class);
        }
    }

    private final WebApplicationContextRunner context = new WebApplicationContextRunner()
            .withUserConfiguration(Config.class);

    @Test
    @DisplayName("default flag leaves commercial-decision-audit routes unregistered")
    void defaultFlagLeavesRoutesUnregistered() {
        context.run(loaded -> {
            assertThat(loaded).hasNotFailed();
            var mvc = MockMvcBuilders.webAppContextSetup(loaded.getSourceApplicationContext()).build();
            mvc.perform(post(CommercialDecisionAuditController.BASE_PATH)
                            .contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isNotFound());
            mvc.perform(get(CommercialDecisionAuditController.BASE_PATH + "/subjects/Q-1/revisions/1/trace"))
                    .andExpect(status().isNotFound());
            mvc.perform(get(CommercialDecisionAuditController.BASE_PATH + "/subjects/Q-1/revisions/1/replay"))
                    .andExpect(status().isNotFound());
            verifyNoInteractions(loaded.getBean(CommercialDecisionAuditService.class));
        });
    }

    @Test
    @DisplayName("explicit enablement registers the audit routes")
    void explicitEnablementRegistersRoutes() {
        context.withPropertyValues("opencrm.quote.commercial-decision-audit.enabled=true").run(loaded -> {
            assertThat(loaded).hasNotFailed();
            assertThat(loaded).hasSingleBean(CommercialDecisionAuditController.class);
        });
    }
}
