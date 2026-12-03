package com.opencrm.pricing.contracted;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The duplicate-key rejection of RecordContractedPriceRequest must stay local to that type: every other body in the
 * service is still read and written by Boot's configured JSON converter.
 */
@Tag("unit")
class RecordContractedPriceJsonWiringTest {

    record Probe(String someValue) {
    }

    @RestController
    static class ProbeController {
        @GetMapping("/probe")
        Probe probe() {
            return new Probe("x");
        }

        @PostMapping("/contracted")
        String contracted(@RequestBody RecordContractedPriceRequest request) {
            return String.valueOf(request.validTo());
        }
    }

    private final WebApplicationContextRunner runner = new WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class,
                    HttpMessageConvertersAutoConfiguration.class, WebMvcAutoConfiguration.class))
            .withUserConfiguration(ProbeController.class, RecordContractedPriceWebConfiguration.class)
            .withPropertyValues("spring.jackson.property-naming-strategy=SNAKE_CASE");

    @Test
    void otherTypesStillUseTheConfiguredServiceMapper() {
        runner.run(context -> MockMvcBuilders.webAppContextSetup(context).build()
                .perform(get("/probe"))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"some_value\":\"x\"}")));
    }

    @Test
    void theContractedPriceBodyStillRejectsDuplicateKeys() {
        runner.withPropertyValues("spring.jackson.property-naming-strategy=LOWER_CAMEL_CASE").run(context -> {
            MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).build();
            for (String type : new String[]{"application/json", "application/merge-patch+json"}) {
                mvc.perform(post("/contracted").contentType(MediaType.parseMediaType(type))
                                .content("{\"validTo\":\"2026-06-30\"}"))
                        .andExpect(status().isOk())
                        .andExpect(content().string("2026-06-30"));
                mvc.perform(post("/contracted").contentType(MediaType.parseMediaType(type))
                                .content("{\"validTo\":\"2026-06-30\",\"validTo\":null}"))
                        .andExpect(status().isBadRequest());
            }
        });
    }
}
