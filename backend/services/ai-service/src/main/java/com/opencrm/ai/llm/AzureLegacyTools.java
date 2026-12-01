package com.opencrm.ai.llm;

import com.fasterxml.jackson.annotation.JsonClassDescription;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openai.core.JsonValue;
import com.openai.models.FunctionDefinition;
import com.openai.models.FunctionParameters;
import com.openai.models.chat.completions.ChatCompletionAssistantMessageParam;
import com.openai.models.chat.completions.ChatCompletionCreateParams;
import com.openai.models.chat.completions.ChatCompletionFunctionTool;
import com.openai.models.chat.completions.ChatCompletionMessage;
import com.openai.models.chat.completions.ChatCompletionMessageToolCall;
import com.openai.models.chat.completions.ChatCompletionToolMessageParam;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.function.FunctionToolCallback;
import org.springframework.ai.tool.resolution.TypeResolverHelper;
import org.springframework.context.annotation.Description;
import org.springframework.context.support.GenericApplicationContext;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/** Resolves only the local Function beans explicitly named by the legacy Azure configuration. */
final class AzureLegacyTools {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final Map<String, ToolCallback> callbacks;
    private final List<ChatCompletionFunctionTool> definitions;

    AzureLegacyTools(Map<String, ToolCallback> callbacks) {
        this.callbacks = Map.copyOf(callbacks);
        this.definitions = callbacks.values().stream().map(AzureLegacyTools::definition).toList();
    }

    static AzureLegacyTools resolve(Set<String> names, GenericApplicationContext context) {
        Map<String, ToolCallback> callbacks = new LinkedHashMap<>();
        if (names != null) {
            names.forEach(name -> callbacks.put(name, callback(context, name)));
        }
        return new AzureLegacyTools(callbacks);
    }

    @SuppressWarnings("unchecked")
    private static ToolCallback callback(GenericApplicationContext context, String name) {
        Function<Object, Object> function = context.getBean(name, Function.class);
        var functionType = TypeResolverHelper.resolveBeanType(context, name);
        var inputType = TypeResolverHelper.getFunctionArgumentType(functionType, 0);
        var annotation = context.findAnnotationOnBean(name, Description.class);
        var inputAnnotation = inputType.resolve(Object.class).getAnnotation(JsonClassDescription.class);
        String description = annotation != null ? annotation.value() : null;
        if ((description == null || description.isBlank()) && inputAnnotation != null) {
            description = inputAnnotation.value();
        }
        if (description == null || description.isBlank()) {
            throw new IllegalArgumentException("Azure tool description is required for " + name);
        }
        return FunctionToolCallback.builder(name, function)
                .description(description).inputType(inputType.getType())
                .toolCallResultConverter((result, type) -> jsonResult(result))
                .build();
    }

    private static String jsonResult(Object result) {
        try {
            return JSON.writeValueAsString(result);
        } catch (JsonProcessingException invalidResult) {
            throw new IllegalArgumentException("Could not serialize Azure tool result", invalidResult);
        }
    }

    private static ChatCompletionFunctionTool definition(ToolCallback callback) {
        var tool = callback.getToolDefinition();
        try {
            var parameters = FunctionParameters.builder();
            var schema = JSON.readTree(tool.inputSchema());
            schema.fields().forEachRemaining(field ->
                    parameters.putAdditionalProperty(field.getKey(), JsonValue.fromJsonNode(field.getValue())));
            return ChatCompletionFunctionTool.builder().function(FunctionDefinition.builder()
                    .name(tool.name()).description(tool.description()).parameters(parameters.build()).build()).build();
        } catch (JsonProcessingException invalidSchema) {
            throw new IllegalArgumentException("Invalid Azure tool schema for " + tool.name(), invalidSchema);
        }
    }

    void advertise(ChatCompletionCreateParams.Builder request) {
        definitions.forEach(request::addTool);
    }

    void appendToolReplies(ChatCompletionMessage message, ChatCompletionCreateParams.Builder followUp) {
        var calls = message.toolCalls().orElse(List.of());
        if (calls.isEmpty()) {
            throw new IllegalStateException("Azure OpenAI finished with tool calls but omitted the calls");
        }
        var functions = calls.stream().map(ChatCompletionMessageToolCall::asFunction).toList();
        // Validate the whole batch before invoking any local callback.
        for (var function : functions) {
            if (!callbacks.containsKey(function.function().name())) {
                throw new IllegalStateException("Azure OpenAI requested a tool that is not configured");
            }
        }
        followUp.addMessage(ChatCompletionAssistantMessageParam.builder().content("").toolCalls(calls).build());
        for (var function : functions) {
            var callback = callbacks.get(function.function().name());
            String result = callback.call(function.function().arguments());
            followUp.addMessage(ChatCompletionToolMessageParam.builder()
                    .toolCallId(function.id()).content(result).build());
        }
    }
}
