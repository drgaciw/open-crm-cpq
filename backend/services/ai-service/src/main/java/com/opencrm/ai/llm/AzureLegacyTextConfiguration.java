package com.opencrm.ai.llm;

import com.openai.azure.AzureOpenAIServiceVersion;
import com.openai.azure.AzureUrlPathMode;
import com.openai.azure.credential.AzureApiKeyCredential;
import com.openai.client.OpenAIClient;
import com.openai.client.okhttp.OpenAIOkHttpClient;
import com.openai.core.Timeout;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.util.Assert;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

/** Creates the Azure provider only for the default, non-policy execution mode. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "opencrm.ai.selection.execution-enabled", havingValue = "false", matchIfMissing = true)
@ConditionalOnProperty(prefix = "spring.ai.azure.openai.chat", name = "enabled", havingValue = "true", matchIfMissing = true)
@EnableConfigurationProperties(AzureLegacyChatOptions.class)
public class AzureLegacyTextConfiguration {

    @Bean(destroyMethod = "close")
    OpenAIClient azureOpenAiClient(
            @Value("${spring.ai.azure.openai.endpoint}") String endpoint,
            @Value("${spring.ai.azure.openai.api-key}") String key,
            @Value("${spring.ai.azure.openai.api-version:2024-02-15-preview}") String version,
            Environment environment) {
        return azureClient(endpoint, key, version, environment).build();
    }

    @Bean
    LegacyTextClient azureLegacyTextClient(OpenAIClient azureOpenAiClient, AzureLegacyChatOptions options,
            GenericApplicationContext context) {
        return new AzureLegacyTextTransport(azureOpenAiClient, options, AzureLegacyTools.resolve(options.functions(), context));
    }

    static OpenAIOkHttpClient.Builder azureClient(String endpoint, String key, String version, Environment environment) {
        Assert.hasText(endpoint, "Azure OpenAI endpoint must be set");
        Assert.hasText(key, "Azure OpenAI API key must be set");
        Assert.hasText(version, "Azure OpenAI API version must be set");
        var connectTimeout = timeout(environment, "AZURE_REQUEST_CONNECT_TIMEOUT", 10_000);
        var writeTimeout = timeout(environment, "AZURE_REQUEST_WRITE_TIMEOUT", 60_000);
        var responseTimeout = timeout(environment, "AZURE_REQUEST_RESPONSE_TIMEOUT", 60_000);
        var readTimeout = timeout(environment, "AZURE_REQUEST_READ_TIMEOUT", 60_000);
        long retrySetting = numericSetting(environment, "AZURE_REQUEST_RETRY_COUNT", 3);
        int retries = retrySetting >= 0 && retrySetting <= Integer.MAX_VALUE ? (int) retrySetting : 3;
        return OpenAIOkHttpClient.builder()
                .baseUrl(endpoint)
                .credential(AzureApiKeyCredential.create(key))
                .azureUrlPathMode(AzureUrlPathMode.LEGACY)
                .azureServiceVersion(AzureOpenAIServiceVersion.fromString(version))
                .followRedirects(false)
                .maxRetries(retries)
                .timeout(Timeout.builder().connect(connectTimeout).write(writeTimeout).read(readTimeout)
                        .request(Duration.ZERO).build())
                .addInterceptor(chain -> {
                    var response = chain.withReadTimeout((int) Math.min(Integer.MAX_VALUE, responseTimeout.toMillis()),
                            TimeUnit.MILLISECONDS).proceed(chain.request());
                    if (response.body() != null) {
                        response.body().source().timeout().timeout(readTimeout.toMillis(), TimeUnit.MILLISECONDS);
                    }
                    int code = response.code();
                    boolean retry = code == 408 || code == 429 || (code >= 500 && code != 501 && code != 505);
                    return response.newBuilder().header("X-Should-Retry", Boolean.toString(retry)).build();
                });
    }

    private static Duration timeout(Environment environment, String key, long defaultMillis) {
        return Duration.ofMillis(Math.max(0, numericSetting(environment, key, defaultMillis)));
    }

    private static long numericSetting(Environment environment, String key, long fallback) {
        String value = environment.getProperty(key);
        if (value == null || value.isEmpty()) {
            return fallback;
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException invalid) {
            return fallback;
        }
    }
}
