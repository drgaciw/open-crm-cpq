package com.opencrm.contract.asset;

import com.opencrm.contract.config.GlobalExceptionHandler;
import com.opencrm.security.web.OpenCrmSecurityAutoConfiguration;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = AssetReadDevModeTest.App.class)
@TestPropertySource(properties = {"opencrm.security.mode=dev",
        "opencrm.assets.dev-tenant-id=bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb"})
class AssetReadDevModeTest {
    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({DevAssetReadConfiguration.class, AssetController.class, AssetQueryController.class,
            AssetReportController.class, GlobalExceptionHandler.class})
    static class App {
        @Bean AssetQueryService query() {
            AssetRepository repository = mock(AssetRepository.class);
            when(repository.findAll(org.mockito.ArgumentMatchers.<Specification<Asset>>any())).thenAnswer(invocation -> {
                assertThat(InstalledBaseReadScope.current().tenantId()).isEqualTo(AssetReadTenantFixture.TID_B);
                return List.of(Asset.builder().accountId("dev-account").build());
            });
            return new AssetQueryService(repository, org.mapstruct.factory.Mappers.getMapper(AssetMapper.class));
        }
        @Bean AssetHistoryStore historyStore() { return mock(AssetHistoryStore.class); }
        @Bean AssetHistoryProjection history(AssetHistoryStore historyStore) {
            return new AssetHistoryProjection(historyStore, mock(AssetRepository.class));
        }
        @Bean AssetReportService reports(AssetHistoryProjection history, AssetHistoryStore historyStore) {
            return new AssetReportService(history, historyStore);
        }
    }

    @Autowired WebApplicationContext context;

    @Test void devModeAllowsTenantScopedAssetReadsWithoutRoles() throws Exception {
        var mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class)).build();
        mvc.perform(get("/api/v1/assets").header("X-Tenant-Id", AssetReadTenantFixture.TID_A)
                        .param("tenantId", AssetReadTenantFixture.TID_A.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].accountId").value("dev-account"));
        mvc.perform(get("/api/v1/assets/1")).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/assets/a/history")).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/assets/a/supersede-chain")).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/assets").param("accountId", "a").param("asOf", "2026-01-01"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/assets/reports/upcoming-renewals")
                        .param("accountId", "a").param("windowStart", "2026-06-01").param("windowEnd", "2026-06-30"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/assets/reports/churn")
                        .param("accountId", "a").param("periodStart", "2026-01-01").param("periodEnd", "2026-06-30"))
                .andExpect(status().isOk());
    }
}
