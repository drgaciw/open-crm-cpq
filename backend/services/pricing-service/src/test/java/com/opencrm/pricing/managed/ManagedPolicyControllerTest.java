package com.opencrm.pricing.managed;

import com.opencrm.pricing.config.GlobalExceptionHandler;
import com.opencrm.security.web.EntraRoleAuthorities;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("unit")
class ManagedPolicyControllerTest {

    private static final String TENANT = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
    private static final String BODY = """
            {
              "key": "SEAT",
              "name": "Named seats",
              "effectiveDate": "2026-01-01",
              "expirationDate": "2027-01-01",
              "region": "US",
              "rules": []
            }
            """;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        AtomicReference<String> version = new AtomicReference<>("v1");
        PolicyCompiler compiler = mock(PolicyCompiler.class);
        when(compiler.compile(any())).thenReturn("package managed;");
        when(compiler.digest(any())).thenAnswer(invocation -> {
            PolicyDefinition definition = invocation.getArgument(0);
            return version.get() + ":" + definition.key() + ":" + definition.effectiveDate();
        });
        PolicyRegistry registry = new PolicyRegistry(compiler, new MemoryManagedPolicyStore(), new ManagedPolicyAuth(),
                new ManagedPolicyProperties(true, TENANT));
        ManagedPolicyController controller = new ManagedPolicyController(registry, new ManagedPolicyCommands(new ObjectMapper()));
        mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .setMessageConverters(new JacksonJsonHttpMessageConverter())
                .build();
        as(TENANT, "author", "DealDesk");
    }

    @AfterEach
    void clearActor() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("create and list use the CRM envelope and the token author")
    void createAndListUseTheEnvelope() throws Exception {
        mvc.perform(post(ManagedPolicyController.PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.message").value("Managed policy draft created"))
                .andExpect(jsonPath("$.data.status").value("DRAFT"))
                .andExpect(jsonPath("$.data.version").value(1))
                .andExpect(jsonPath("$.data.author").value(oid("author")))
                .andExpect(jsonPath("$.data.actions[0]").value("submit"))
                .andExpect(jsonPath("$.data.definition.key").value("SEAT"));

        mvc.perform(get(ManagedPolicyController.PATH))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].status").value("DRAFT"));
    }

    @Test
    @DisplayName("a body author is ignored as identity and a blank digest is rejected")
    void identityAndDigestAreNotTakenFromTheBody() throws Exception {
        mvc.perform(post(ManagedPolicyController.PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY.replace("\"key\"", "\"author\": \"spoofed\", \"key\"")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.errorCode").value(PolicyRegistry.IDENTITY_NOT_ACCEPTED));
        mvc.perform(get(ManagedPolicyController.PATH))
                .andExpect(jsonPath("$.data.length()").value(0));

        String created = mvc.perform(post(ManagedPolicyController.PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        long id = new ObjectMapper().readTree(created).path("data").path("id").asLong();

        mvc.perform(post(ManagedPolicyController.PATH + "/" + id + "/submit")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"digest\":\" \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value(PolicyRegistry.DIGEST_REQUIRED));
        mvc.perform(post(ManagedPolicyController.PATH + "/" + id + "/submit")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"digest\":\"abc\",\"author\":\"spoofed\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value(PolicyRegistry.IDENTITY_NOT_ACCEPTED));
    }

    @Test
    @DisplayName("CFO cannot draft")
    void cfoCannotDraft() throws Exception {
        as(TENANT, "finance", "CFO");
        mvc.perform(post(ManagedPolicyController.PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.errorCode").value(PolicyRegistry.ROLE_FORBIDDEN));
    }

    private static void as(String tenant, String subject, String... roles) {
        Jwt jwt = Jwt.withTokenValue("fixture")
                .header("alg", "none")
                .subject(subject)
                .claim("tid", tenant)
                .claim("oid", oid(subject))
                .claim("scp", "access_as_user")
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt,
                Arrays.stream(roles)
                        .map(role -> new SimpleGrantedAuthority(EntraRoleAuthorities.authorityFor(role)))
                        .toList()));
    }

    private static String oid(String subject) {
        return UUID.nameUUIDFromBytes(("oid:" + subject).getBytes(StandardCharsets.UTF_8)).toString();
    }
}
