package com.opencrm.configuration.session;

import com.opencrm.common.dto.ConfigurationValidationResult;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.configuration.constraint.ConstraintSolver;
import com.opencrm.configuration.dto.ConfigurationSessionDto;
import com.opencrm.configuration.mapper.ConfigurationSessionMapper;
import com.opencrm.configuration.mapper.ConfigurationSessionMapperImpl;
import com.opencrm.configuration.model.ConfigurationModelCache;
import com.opencrm.configuration.model.ConfigurationModelCompiler;
import com.opencrm.configuration.product.ProductConfigurationRuleClient;
import com.opencrm.configuration.product.ProductConfigurationRuleDto;
import com.opencrm.security.test.TestCallers;
import com.opencrm.security.test.TestTokens;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.HashMap;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

/**
 * DRG-427 review fix: ApplyDefaults through the real solver and the real evaluation core. A default the solver
 * skips must not be re-added by the evaluation, so the session stays valid.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("ApplyDefaults then evaluate, real solver (DRG-427)")
class ConfigurationSessionApplyDefaultsThenEvaluateTest {

    private static final String TENANT = "tenant-a";
    private static final String OWNER = TestTokens.oidOf("user-1");

    @Mock private ConfigurationSessionRepository sessionRepository;
    @Mock private ProductConfigurationRuleClient ruleClient;
    private ConstraintSolver constraintSolver;
    @Mock private OutboxEventPublisher outboxEventPublisher;
    @Mock private ConfigurationModelCache configurationModelCache;
    @Mock private ConfigurationModelCompiler configurationModelCompiler;
    @Spy private ConfigurationSessionMapper sessionMapper = new ConfigurationSessionMapperImpl();

    private ConfigurationSessionService service;

    private ConfigurationSession session;

    private static ProductConfigurationRuleDto rule(long id, String type, long source, long target) {
        return ProductConfigurationRuleDto.builder()
                .id(id).ruleType(type).sourceProductId(source).targetProductId(target).status("ACTIVE").build();
    }

    @AfterEach
    void signOut() {
        TestCallers.clear();
    }

    @BeforeEach
    void setUp() {
        TestCallers.signInUserInTenant("user-1", TENANT, null, "CPQ.User");
        constraintSolver = new ConstraintSolver(ruleClient);
        service = new ConfigurationSessionService(sessionRepository, constraintSolver, outboxEventPublisher,
                configurationModelCache, configurationModelCompiler, sessionMapper,
                org.mockito.Mockito.mock(com.opencrm.configuration.product.ProductOwnershipClient.class));
        session = ConfigurationSession.builder()
                .productId("10").userId(OWNER).tenantId(TENANT).status(ConfigurationStatus.IN_PROGRESS)
                .selections(new HashMap<>()).build();
        session.setId(1L);
        lenient().when(sessionRepository.findById(1L)).thenReturn(Optional.of(session));
        lenient().when(sessionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    @DisplayName("10 DEFAULT 20, 10 DEFAULT 30, 20 EXCLUDES 30: only 20 is applied and the session stays valid")
    void skippedDefaultIsNotReAddedByEvaluate() {
        when(ruleClient.getRulesForProduct(10L)).thenReturn(List.of(
                rule(1, "DEFAULT", 10, 20), rule(2, "DEFAULT", 10, 30)));
        when(ruleClient.getRulesForProduct(20L)).thenReturn(List.of(rule(3, "EXCLUDES", 20, 30)));
        lenient().when(ruleClient.getRulesForProduct(30L)).thenReturn(List.of());

        ConfigurationSessionDto dto = service.applyDefaults(1L);

        assertThat(dto.getSelections()).containsOnlyKeys("default-20");
        assertThat(dto.isValid()).isTrue();
        assertThat(dto.getOpenViolations()).isEmpty();
        ConfigurationValidationResult again = constraintSolver.evaluate(session);
        assertThat(again.isValid()).isTrue();
        assertThat(again.getViolations()).isEmpty();
    }
}
