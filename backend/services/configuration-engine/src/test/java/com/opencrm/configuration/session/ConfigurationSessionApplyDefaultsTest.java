package com.opencrm.configuration.session;

import com.opencrm.common.dto.ConfigurationValidationResult;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.configuration.constraint.ConstraintSolver;
import com.opencrm.configuration.dto.ConfigurationSessionDto;
import com.opencrm.configuration.mapper.ConfigurationSessionMapper;
import com.opencrm.configuration.model.ConfigurationModelCache;
import com.opencrm.configuration.model.ConfigurationModelCompiler;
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
import org.springframework.security.access.prepost.PreAuthorize;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** DRG-427 / BC-02-04 ApplyDefaults at the service and controller boundary. */
@ExtendWith(MockitoExtension.class)
@DisplayName("ApplyDefaults (DRG-427)")
class ConfigurationSessionApplyDefaultsTest {

    private static final String TENANT = "tenant-a";
    private static final String OWNER = TestTokens.oidOf("user-1");

    @Mock private ConfigurationSessionRepository sessionRepository;
    @Mock private ConstraintSolver constraintSolver;
    @Mock private OutboxEventPublisher outboxEventPublisher;
    @Mock private ConfigurationModelCache configurationModelCache;
    @Mock private ConfigurationModelCompiler configurationModelCompiler;
    @Mock private ConfigurationSessionMapper sessionMapper;

    @InjectMocks private ConfigurationSessionService service;

    private ConfigurationSession session;

    @AfterEach
    void signOut() {
        TestCallers.clear();
    }

    @BeforeEach
    void setUp() {
        TestCallers.signInUserInTenant("user-1", TENANT, null, "CPQ.User");
        session = ConfigurationSession.builder()
                .productId("10").userId(OWNER).tenantId(TENANT)
                .status(ConfigurationStatus.IN_PROGRESS)
                .selections(new HashMap<>()).build();
        session.setId(1L);
        lenient().when(sessionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        lenient().when(constraintSolver.evaluate(any())).thenReturn(ConfigurationValidationResult.ok());
        lenient().when(sessionMapper.toDto(any(ConfigurationSession.class))).thenAnswer(inv -> {
            ConfigurationSession s = inv.getArgument(0);
            return ConfigurationSessionDto.builder().id(s.getId()).selections(Map.copyOf(s.getSelections()))
                    .defaultedOptionKeys(s.getDefaultedOptionKeys()).valid(s.isValid()).build();
        });
    }

    @Test
    @DisplayName("AC2: applied defaults are selected and marked as defaulted")
    void appliedDefaultsAreMarked() {
        when(sessionRepository.findById(1L)).thenReturn(Optional.of(session));
        when(constraintSolver.defaultSelections(session)).thenReturn(new LinkedHashMap<>(Map.of("default-20", "20")));

        ConfigurationSessionDto dto = service.applyDefaults(1L);

        assertThat(dto.getSelections()).containsEntry("default-20", "20");
        assertThat(dto.getDefaultedOptionKeys()).containsExactly("default-20");
        assertThat(dto.isValid()).isTrue();
    }

    @Test
    @DisplayName("AC2: the seller choosing a defaulted option explicitly clears its marker")
    void explicitSelectionClearsMarker() {
        session.getSelections().put("default-20", "20");
        session.getDefaultedOptionKeys().add("default-20");
        when(sessionRepository.findById(1L)).thenReturn(Optional.of(session));
        when(constraintSolver.availableOptionIds(any())).thenReturn(List.of());

        ConfigurationSessionDto dto = service.addSelection(1L, "default-20", "20");

        assertThat(dto.getDefaultedOptionKeys()).isEmpty();
    }

    @Test
    @DisplayName("AC2: removing a defaulted option clears its marker")
    void removalClearsMarker() {
        session.getSelections().put("default-20", "20");
        session.getDefaultedOptionKeys().add("default-20");
        when(sessionRepository.findById(1L)).thenReturn(Optional.of(session));
        when(constraintSolver.availableOptionIds(any())).thenReturn(List.of());

        ConfigurationSessionDto dto = service.removeSelection(1L, "default-20");

        assertThat(dto.getDefaultedOptionKeys()).isEmpty();
    }

    @Test
    @DisplayName("nothing to apply: no change and no event")
    void nothingToApply() {
        when(sessionRepository.findById(1L)).thenReturn(Optional.of(session));
        when(constraintSolver.defaultSelections(session)).thenReturn(Map.of());

        ConfigurationSessionDto dto = service.applyDefaults(1L);

        assertThat(dto.getDefaultedOptionKeys()).isEmpty();
        verify(outboxEventPublisher, never()).publish(any(), any(), any(), any());
    }

    @Test
    @DisplayName("cross-tenant negative: another tenant's session is 404 and no default is computed")
    void crossTenantIsNotFound() {
        session.setTenantId("tenant-b");
        when(sessionRepository.findById(1L)).thenReturn(Optional.of(session));

        assertThatThrownBy(() -> service.applyDefaults(1L)).isInstanceOf(ResourceNotFoundException.class);
        verify(constraintSolver, never()).defaultSelections(any());
    }

    @Test
    @DisplayName("only the session owner may apply defaults (403)")
    void nonOwnerIsForbidden() {
        session.setUserId(TestTokens.oidOf("someone-else"));
        when(sessionRepository.findById(1L)).thenReturn(Optional.of(session));

        assertThatThrownBy(() -> service.applyDefaults(1L)).isInstanceOf(BusinessException.class);
        verify(constraintSolver, never()).defaultSelections(any());
    }

    @Test
    @DisplayName("a frozen configuration rejects ApplyDefaults")
    void frozenIsRejected() {
        session.setStatus(ConfigurationStatus.FROZEN);
        when(sessionRepository.findById(1L)).thenReturn(Optional.of(session));

        assertThatThrownBy(() -> service.applyDefaults(1L)).isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("roles-only ruling: the endpoint carries a role gate")
    void endpointHasRoleGate() throws Exception {
        Method m = ConfigurationSessionController.class.getMethod("applyDefaults", Long.class);
        PreAuthorize gate = m.getAnnotation(PreAuthorize.class);
        assertThat(gate).isNotNull();
        assertThat(gate.value()).contains("ROLE_CPQ_USER").contains("ROLE_DEAL_DESK")
                .contains("ROLE_SALES_VP").contains("ROLE_CFO");
    }
}
