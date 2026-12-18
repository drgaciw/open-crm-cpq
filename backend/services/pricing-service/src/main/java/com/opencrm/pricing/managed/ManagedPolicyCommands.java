package com.opencrm.pricing.managed;

import com.opencrm.common.exception.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.Set;

/** Parses managed-policy bodies and refuses identity fields. Author and tenant always come from the token. */
@Component
class ManagedPolicyCommands {

    private static final Set<String> IDENTITY = Set.of(
            "author", "approver", "tenantId", "tenant", "status", "id", "version", "actions", "digest");

    private final ObjectMapper json;

    ManagedPolicyCommands(ObjectMapper json) {
        this.json = json;
    }

    PolicyDefinition definition(JsonNode body) {
        requireObject(body);
        for (String name : IDENTITY) {
            JsonNode value = body.get(name);
            if (value != null && !value.isNull()) {
                throw new BusinessException("Identity is taken from the verified token",
                        HttpStatus.BAD_REQUEST, PolicyRegistry.IDENTITY_NOT_ACCEPTED);
            }
        }
        try {
            return json.treeToValue(body, PolicyDefinition.class);
        } catch (RuntimeException ex) {
            throw malformed();
        }
    }

    String digest(JsonNode body) {
        requireObject(body);
        for (String name : body.propertyNames()) {
            if (!"digest".equals(name)) {
                throw new BusinessException("Identity is taken from the verified token",
                        HttpStatus.BAD_REQUEST, PolicyRegistry.IDENTITY_NOT_ACCEPTED);
            }
        }
        JsonNode value = body.get("digest");
        if (value == null || value.isNull() || !value.isTextual() || value.textValue().isBlank()) {
            throw new BusinessException("Digest is required", HttpStatus.BAD_REQUEST, PolicyRegistry.DIGEST_REQUIRED);
        }
        return value.textValue();
    }

    private static void requireObject(JsonNode body) {
        if (body == null || !body.isObject()) {
            throw malformed();
        }
    }

    private static BusinessException malformed() {
        return new BusinessException("Malformed managed policy request",
                HttpStatus.BAD_REQUEST, PolicyRegistry.MALFORMED_REQUEST);
    }
}
