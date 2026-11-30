package com.opencrm.ai.selection.execution;

import com.openai.client.OpenAIClient;
import com.opencrm.ai.llm.AzureLegacyTextConfiguration;
import com.opencrm.ai.llm.LegacyTextClient;
import com.opencrm.ai.llm.LlmAdapter;
import com.opencrm.ai.llm.SpringAiLlmAdapter;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.context.PropertyPlaceholderAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import java.nio.file.Path;
import static org.assertj.core.api.Assertions.assertThat;

@Tag("unit")
class OpenRouterExecutionConfigurationTest {
    @TempDir Path directory;

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(PropertyPlaceholderAutoConfiguration.class))
            .withUserConfiguration(OpenRouterExecutionConfiguration.class, SpringAiLlmAdapter.class,
                    AzureLegacyTextConfiguration.class);

    @Test void defaultAzurePathBootstrapsWithoutOpenRouterSecretsOnCurrentBoot() {
        runner.withPropertyValues("spring.ai.azure.openai.api-key=synthetic-azure-key",
                "spring.ai.azure.openai.endpoint=https://synthetic.invalid").run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(LlmAdapter.class).hasSingleBean(SpringAiLlmAdapter.class);
            assertThat(context).hasSingleBean(OpenAIClient.class).hasSingleBean(LegacyTextClient.class)
                    .doesNotHaveBean(OpenRouterLlmAdapter.class).doesNotHaveBean(UnavailableLegacyChatClient.class);
        });
    }

    @Test void optInPathBootstrapsWithoutAzureCredentialOrClient() {
        runner.withPropertyValues("opencrm.ai.selection.execution-enabled=true",
                "opencrm.ai.selection.profile-file=" + directory.resolve("profile.json"),
                "opencrm.ai.selection.catalog-file=" + directory.resolve("catalog.json"),
                "opencrm.ai.selection.policy-directory=" + directory.resolve("policies"),
                "opencrm.ai.selection.audit-file=" + directory.resolve("audit.jsonl"),
                "opencrm.ai.selection.api-key=synthetic-openrouter-key").run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(LlmAdapter.class).hasSingleBean(OpenRouterLlmAdapter.class);
            assertThat(context).hasSingleBean(UnavailableLegacyChatClient.class)
                    .doesNotHaveBean(SpringAiLlmAdapter.class).doesNotHaveBean(OpenAIClient.class);
        });
    }

    @Test void defaultModeDoesNotStartAClientWhenAzureChatIsDisabled() {
        runner.withPropertyValues("spring.ai.azure.openai.chat.enabled=false").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasRootCauseInstanceOf(NoSuchBeanDefinitionException.class);
        });
    }

    @Test void defaultAzureFailsBeforeDispatchForAnUnknownNamedFunction() {
        runner.withPropertyValues("spring.ai.azure.openai.api-key=synthetic-azure-key",
                "spring.ai.azure.openai.endpoint=https://synthetic.invalid",
                "spring.ai.azure.openai.chat.options.functions[0]=executePricingTool").run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).hasRootCauseInstanceOf(NoSuchBeanDefinitionException.class)
                            .hasStackTraceContaining("executePricingTool");
                });
    }

    @Test void optInWithoutConfigurationFailsClosed() {
        runner.withPropertyValues("opencrm.ai.selection.execution-enabled=true").run(context ->
                assertThat(context).hasFailed());
    }
}
