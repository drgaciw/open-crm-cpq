package com.opencrm.configuration.config;

import com.opencrm.configuration.evaluate.ConfigurationEvaluateController;
import com.opencrm.configuration.evaluate.StatelessConfigurationEvaluator;
import com.opencrm.configuration.session.ConfigurationSessionController;
import com.opencrm.configuration.session.ConfigurationSessionService;
import com.opencrm.security.CurrentActor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DRG-973 route-drift guard: the {@code /api/v1/configurations/**} routes the real controllers register (read from
 * {@link RequestMappingHandlerMapping#getHandlerMethods()}) must equal the expected-rule table. A new route fails
 * here until it is added to {@link ConfigurationRouteRules} with a rule, which the chain test then enforces.
 */
@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = ConfigurationRouteDriftTest.App.class)
@DisplayName("configuration-engine route drift guard")
class ConfigurationRouteDriftTest {

    @EnableWebMvc
    static class App {
        @Bean
        ConfigurationSessionController sessionController() {
            return new ConfigurationSessionController(Mockito.mock(ConfigurationSessionService.class),
                    new CurrentActor("service:configuration-engine", false));
        }

        @Bean
        ConfigurationEvaluateController evaluateController() {
            return new ConfigurationEvaluateController(Mockito.mock(StatelessConfigurationEvaluator.class));
        }
    }

    @Autowired
    private RequestMappingHandlerMapping mapping;

    @Test
    @DisplayName("every real /api/v1/configurations route is in the rule table, and the table has no stale entry")
    void routesMatchTable() {
        Set<String> actual = new TreeSet<>();
        for (RequestMappingInfo info : mapping.getHandlerMethods().keySet()) {
            for (String pattern : info.getPathPatternsCondition().getPatternValues()) {
                if (pattern.startsWith(ConfigurationRouteRules.BASE)) {
                    info.getMethodsCondition().getMethods()
                            .forEach(method -> actual.add(method.name() + " " + pattern));
                }
            }
        }
        Set<String> expected = new TreeSet<>();
        ConfigurationRouteRules.ROUTES.forEach(route -> expected.add(route.key()));

        assertThat(actual).isNotEmpty().containsExactlyInAnyOrderElementsOf(expected);
    }
}
