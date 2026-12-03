package com.opencrm.pricing.contracted;

import org.springframework.context.annotation.Configuration;
import org.springframework.core.ResolvableType;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverters;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads {@link RecordContractedPriceRequest} with duplicate keys rejected, so that a trailing {@code "validTo": null}
 * cannot open a closed window. Uses a copy of the service mapper; the mapper itself is unchanged.
 *
 * <p>The converter must not be a bean: Boot configures its own JSON converter only when no
 * {@link JacksonJsonHttpMessageConverter} bean exists, so one would change JSON handling for the whole service.
 */
@Configuration(proxyBeanMethods = false)
class RecordContractedPriceWebConfiguration implements WebMvcConfigurer {

    private final JsonMapper mapper;

    RecordContractedPriceWebConfiguration(JsonMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public void configureMessageConverters(HttpMessageConverters.ServerBuilder builder) {
        builder.addCustomConverter(new StrictConverter(
                mapper.rebuild().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build()));
    }

    private static final class StrictConverter extends JacksonJsonHttpMessageConverter {

        StrictConverter(JsonMapper mapper) {
            super(mapper);
        }

        @Override
        public boolean canRead(ResolvableType type, MediaType mediaType) {
            return RecordContractedPriceRequest.class.equals(type.resolve()) && super.canRead(type, mediaType);
        }

        @Override
        public boolean canWrite(ResolvableType type, Class<?> valueClass, MediaType mediaType) {
            return false;
        }

        @Override
        public boolean canWrite(Class<?> clazz, MediaType mediaType) {
            return false;
        }
    }
}
