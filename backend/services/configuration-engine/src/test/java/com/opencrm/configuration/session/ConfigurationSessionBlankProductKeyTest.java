package com.opencrm.configuration.session;

import com.opencrm.common.dto.ConfigurationValidationResult;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.configuration.constraint.ConstraintSolver;
import com.opencrm.configuration.dto.ConfigurationSessionDto;
import com.opencrm.configuration.mapper.ConfigurationSessionMapper;
import com.opencrm.configuration.model.ConfigurationModel;
import com.opencrm.configuration.model.ConfigurationModelCache;
import com.opencrm.configuration.model.ConfigurationModelCompiler;
import com.opencrm.configuration.product.ProductOwnershipClient;
import com.opencrm.security.test.TestCallers;
import com.opencrm.security.test.TestTokens;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.HashMap;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * DRG-985 AC-2: a session row that already holds a blank productId (saved before blank ids were normalised) is
 * still compiled and cached under its bundle id, not under the blank string.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("DRG-985 configuration session: model key for a blank productId")
class ConfigurationSessionBlankProductKeyTest {

    private static final String TENANT = "tenant-a";

    @Mock private ConfigurationSessionRepository sessionRepository;
    @Mock private ConstraintSolver constraintSolver;
    @Mock private OutboxEventPublisher outboxEventPublisher;
    @Mock private ConfigurationModelCache configurationModelCache;
    @Mock private ConfigurationModelCompiler configurationModelCompiler;
    @Mock private ConfigurationSessionMapper sessionMapper;
    @Mock private ProductOwnershipClient productOwnership;

    @InjectMocks private ConfigurationSessionService sessionService;

    @BeforeEach
    void signIn() {
        TestCallers.signInUserInTenant("user-1", TENANT, null, "CPQ.User");
        lenient().when(sessionMapper.toDto(any(ConfigurationSession.class))).thenReturn(new ConfigurationSessionDto());
    }

    @AfterEach
    void signOut() {
        TestCallers.clear();
    }

    @Test
    @DisplayName("validate on a stored session with productId \"\" and a bundle keys the model on the bundle id")
    void validateKeysOnBundleWhenStoredProductIdIsBlank() {
        ConfigurationSession session = ConfigurationSession.builder()
                .productId("")
                .bundleId("7")
                .userId(TestTokens.oidOf("user-1"))
                .tenantId(TENANT)
                .status(ConfigurationStatus.IN_PROGRESS)
                .valid(false)
                .selections(new HashMap<>())
                .build();
        session.setId(9L);
        when(sessionRepository.findById(9L)).thenReturn(Optional.of(session));
        when(sessionRepository.save(any())).thenReturn(session);
        when(configurationModelCache.getOrCompile(any(), any()))
                .thenReturn(new ConfigurationModel("7", "bundle-7-v1", Instant.now()));
        when(constraintSolver.evaluate(session)).thenReturn(ConfigurationValidationResult.builder().valid(true).build());

        sessionService.validate(9L);

        verify(configurationModelCache).getOrCompile(eq("7"), any());
    }
}
