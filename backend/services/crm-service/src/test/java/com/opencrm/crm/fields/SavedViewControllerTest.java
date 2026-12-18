package com.opencrm.crm.fields;

import com.opencrm.crm.config.GlobalExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-901: saved views share the field registry's publication guard. Until the owner lifts
 * {@code FIELD_REGISTRY_NOT_READY} (docs/uat/crm-field-registry-publication.md), every route answers 503.
 */
@ExtendWith(MockitoExtension.class)
class SavedViewControllerTest {

    private static final String BODY = """
            {"entity":"ORGANIZATION","name":"My accounts","visibility":"PRIVATE",
             "filter":[{"key":"industry","op":"EQ","value":"Retail"}],
             "sort":{"key":"name","direction":"ASC"},"columns":["name","industry"]}
            """;

    @Mock
    private SavedViewService savedViewService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        mockMvc = MockMvcBuilders.standaloneSetup(new SavedViewController(savedViewService,
                        Optional.of(FieldDefinitionController.FixtureAccess.ENABLED)))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setValidator(validator)
                .build();
    }

    @Test
    void shippedSavedViewsRefuseEveryRouteWithoutCallingTheService() throws Exception {
        MockMvc shipped = MockMvcBuilders.standaloneSetup(new SavedViewController(savedViewService, Optional.empty()))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        shipped.perform(get("/api/v1/saved-views").param("tenant", FixtureTenants.A).param("entity", "ORGANIZATION"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.errorCode").value("FIELD_REGISTRY_NOT_READY"));
        shipped.perform(post("/api/v1/saved-views").param("tenant", FixtureTenants.A)
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.errorCode").value("FIELD_REGISTRY_NOT_READY"));
        shipped.perform(get("/api/v1/saved-views/1").param("tenant", FixtureTenants.A))
                .andExpect(status().isServiceUnavailable());
        shipped.perform(put("/api/v1/saved-views/1").param("tenant", FixtureTenants.A)
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isServiceUnavailable());
        shipped.perform(delete("/api/v1/saved-views/1").param("tenant", FixtureTenants.A))
                .andExpect(status().isServiceUnavailable());

        verifyNoInteractions(savedViewService);
    }

    @Test
    void createReturns201AndBindsTheRequest() throws Exception {
        when(savedViewService.create(eq(FixtureTenants.A), any())).thenReturn(response());

        mockMvc.perform(post("/api/v1/saved-views").param("tenant", FixtureTenants.A)
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.id").value(5))
                .andExpect(jsonPath("$.data.columns[1]").value("industry"));

        verify(savedViewService).create(FixtureTenants.A, new SavedViewCreateRequest(FieldEntityKind.ORGANIZATION,
                "My accounts", SavedViewVisibility.PRIVATE,
                List.of(new SavedViewCondition("industry", SavedViewOperator.EQ, "Retail")),
                new SavedViewSort("name", SavedViewSort.Direction.ASC), List.of("name", "industry")));
    }

    @Test
    void createValidatesBeforeTheServiceRuns() throws Exception {
        mockMvc.perform(post("/api/v1/saved-views").param("tenant", FixtureTenants.A)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"entity":"ORGANIZATION","name":"","visibility":"PRIVATE","columns":[]}
                                """))
                .andExpect(status().isUnprocessableContent());

        verifyNoInteractions(savedViewService);
    }

    @Test
    void deleteReturns204() throws Exception {
        mockMvc.perform(delete("/api/v1/saved-views/5").param("tenant", FixtureTenants.A))
                .andExpect(status().isNoContent());

        verify(savedViewService).delete(FixtureTenants.A, 5L);
    }

    private static SavedViewResponse response() {
        return new SavedViewResponse(5L, FixtureTenants.A, FieldEntityKind.ORGANIZATION, "owner-oid", "My accounts",
                SavedViewVisibility.PRIVATE, List.of(new SavedViewCondition("industry", SavedViewOperator.EQ, "Retail")),
                new SavedViewSort("name", SavedViewSort.Direction.ASC), List.of("name", "industry"),
                "owner-oid", "owner-oid", 0L);
    }
}
