package com.company.assurance.dbops.iam.client;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

import com.company.assurance.dbops.iam.exception.IamErrorCode;
import com.company.assurance.dbops.iam.exception.IamException;
import com.company.assurance.dbops.iam.model.IamUser;

import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

public final class ScimUserResponseParser {

    private static final String CORE_USER_SCHEMA = "urn:ietf:params:scim:schemas:core:2.0:User";

    private static final String WSO2_SYSTEM_SCHEMA = "urn:scim:wso2:schema";

    private static final String SCIM_ERROR_SCHEMA = "urn:ietf:params:scim:api:messages:2.0:Error";

    private static final int MAX_RESPONSE_BYTES = 64 * 1024;
    private static final int MAX_SCHEMA_COUNT = 32;
    private static final int MAX_SCHEMA_LENGTH = 512;
    private static final int MAX_ACCOUNT_STATE_LENGTH = 128;

    private final JsonMapper jsonMapper = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    public Optional<IamUser> parse(String requestedUserId,
                                   Wso2ScimHttpClient.ScimResponse response) {

        if (requestedUserId == null || requestedUserId.isBlank()) {
            throw new IamException(IamErrorCode.INVALID_IAM_USER_ID);
        }

        if (response == null) {
            throw invalidResponse();
        }

        var root = readResponseBody(response.body());

        return switch (response.statusCode()) {
            case 200 -> Optional.of(parseUser(requestedUserId, root));

            case 404 -> {
                validateNotFoundResponse(root);

                yield Optional.empty();
            }

            default -> throw invalidResponse();
        };
    }

    private JsonNode readResponseBody(byte[] body) {

        if (body == null || body.length == 0 || body.length > MAX_RESPONSE_BYTES) {

            throw invalidResponse();
        }

        try {
            var root = jsonMapper.readTree(body);

            if (root == null || !root.isObject()) {
                throw invalidResponse();
            }

            return root;

        } catch (JacksonException exception) {

            // Never propagate raw JSON parsing exceptions.
            throw invalidResponse();
        }
    }

    private IamUser parseUser(String requestedUserId,
                              JsonNode root) {

        var schemas = readSchemas(root);

        if (!schemas.contains(CORE_USER_SCHEMA) || schemas.contains(SCIM_ERROR_SCHEMA)) {

            throw invalidResponse();
        }

        var returnedUserId = readRequiredString(root, "id", 128);

        if (!requestedUserId.equals(returnedUserId)) {
            throw new IamException(IamErrorCode.IAM_IDENTITY_MISMATCH);
        }

        var systemAttributes = readSystemAttributes(root, schemas);

        return new IamUser(returnedUserId,
                           readOptionalBoolean(root, "active"),
                           readOptionalBoolean(systemAttributes, "accountDisabled"),
                           readOptionalBoolean(systemAttributes, "accountLocked"),
                           readOptionalString(systemAttributes, "accountState", MAX_ACCOUNT_STATE_LENGTH));
    }

    private void validateNotFoundResponse(JsonNode root) {

        var schemas = readSchemas(root);

        if (!schemas.equals(Set.of(SCIM_ERROR_SCHEMA))) {
            throw invalidResponse();
        }

        var status = readRequiredString(root, "status", 3);

        if (!"404".equals(status)) {
            throw invalidResponse();
        }

        if (readAttribute(root, "id") != null) {
            throw invalidResponse();
        }
    }

    private static Set<String> readSchemas(JsonNode root) {

        var schemaNode = readAttribute(root, "schemas");

        if (schemaNode == null || !schemaNode.isArray() || schemaNode.isEmpty() || schemaNode.size() > MAX_SCHEMA_COUNT) {

            throw invalidResponse();
        }

        Set<String> schemas = new HashSet<>();

        for (JsonNode node : schemaNode) {

            if (!node.isString()) {
                throw invalidResponse();
            }

            String schema = node.stringValue();

            if (!isValidString(schema, MAX_SCHEMA_LENGTH) || !schemas.add(schema)) {

                throw invalidResponse();
            }
        }

        return schemas;
    }

    private static JsonNode readSystemAttributes(JsonNode root,
                                                 Set<String> schemas) {

        var systemNode = readAttribute(root, WSO2_SYSTEM_SCHEMA);

        if (systemNode == null) {
            return null;
        }

        if (!systemNode.isObject() || !schemas.contains(WSO2_SYSTEM_SCHEMA)) {

            throw invalidResponse();
        }

        return systemNode;
    }

    private static Boolean readOptionalBoolean(JsonNode parent,
                                               String attribute) {

        var node = readAttribute(parent, attribute);

        if (node == null || node.isNull()) {
            return null;
        }

        if (!node.isBoolean()) {
            throw invalidResponse();
        }

        return node.booleanValue();
    }

    private static String readRequiredString(JsonNode parent,
                                             String attribute,
                                             int maximumLength) {

        var value = readOptionalString(parent, attribute, maximumLength);

        if (value == null) {
            throw invalidResponse();
        }

        return value;
    }

    private static String readOptionalString(JsonNode parent,
                                             String attribute,
                                             int maximumLength) {

        var node = readAttribute(parent, attribute);

        if (node == null || node.isNull()) {
            return null;
        }

        if (!node.isString()) {
            throw invalidResponse();
        }

        var value = node.stringValue();

        if (!isValidString(value, maximumLength)) {
            throw invalidResponse();
        }

        return value;
    }

    private static JsonNode readAttribute(JsonNode parent,
                                          String attribute) {

        if (parent == null) {
            return null;
        }

        if (!parent.isObject()) {
            throw invalidResponse();
        }

        JsonNode result = null;

        for (var property : parent.properties()) {

            if (attribute.equalsIgnoreCase(property.getKey())) {

                // Reject case-insensitive duplicate attributes.
                if (result != null) {
                    throw invalidResponse();
                }

                result = property.getValue();
            }
        }

        return result;
    }

    private static boolean isValidString(String value,
                                         int maximumLength) {

        return value != null && !value.isBlank() && value.length() <= maximumLength && value.equals(value.strip()) && value.codePoints()
                .noneMatch(Character::isISOControl);
    }

    private static IamException invalidResponse() {

        return new IamException(IamErrorCode.IAM_INVALID_RESPONSE);
    }
}
