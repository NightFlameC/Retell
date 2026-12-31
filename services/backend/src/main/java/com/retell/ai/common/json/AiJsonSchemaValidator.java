package com.retell.ai.common.json;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 面向 packages/contracts/schemas/ai-*.json 的 JSON Schema（Draft 2020-12 核心子集）校验器。
 * 支持从仓库契约目录读取 Schema，同时内置容器化部署时的兜底 Schema，确保开发与 Docker 运行一致。
 */
public class AiJsonSchemaValidator {

    private final Path schemasDir;
    private final Map<String, Map<String, Object>> schemaCache = new ConcurrentHashMap<>();

    public AiJsonSchemaValidator(String configuredSchemasDir) {
        this.schemasDir = resolveSchemasDir(configuredSchemasDir);
    }

    /**
     * 校验已解析的 JSON 值是否符合指定 Schema 文件（例如 "ai-question.json"）。
     *
     * @return 错误列表；为空表示校验通过
     */
    public List<String> validate(String schemaFileName, Object instance) {
        Map<String, Object> rootSchema = loadSchema(schemaFileName);
        List<String> errors = new ArrayList<>();
        validateNode(instance, rootSchema, rootSchema, "$", errors);
        return errors;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> loadSchema(String schemaFileName) {
        return schemaCache.computeIfAbsent(schemaFileName, name -> {
            if (schemasDir != null) {
                Path file = schemasDir.resolve(name);
                if (Files.isRegularFile(file)) {
                    try {
                        String raw = Files.readString(file, StandardCharsets.UTF_8);
                        return AiJson.parseObject(raw);
                    } catch (IOException e) {
                        throw new IllegalStateException("Failed to read schema file: " + file, e);
                    }
                }
            }
            String fallback = BuiltinAiSchemas.get(name);
            if (fallback != null) {
                return AiJson.parseObject(fallback);
            }
            throw new IllegalStateException("AI JSON Schema not found: " + name);
        });
    }

    private static Path resolveSchemasDir(String configured) {
        List<Path> candidates = new ArrayList<>();
        if (configured != null && !configured.isBlank()) {
            candidates.add(Path.of(configured));
            candidates.add(Path.of("..", "..").resolve(configured).normalize());
        }
        candidates.add(Path.of("packages", "contracts", "schemas"));
        candidates.add(Path.of("..", "..", "packages", "contracts", "schemas").normalize());
        for (Path p : candidates) {
            if (Files.isDirectory(p)) {
                return p;
            }
        }
        return configured != null ? Path.of(configured) : null;
    }

    @SuppressWarnings("unchecked")
    private void validateNode(
            Object value,
            Map<String, Object> schema,
            Map<String, Object> rootSchema,
            String path,
            List<String> errors
    ) {
        if (schema.containsKey("$ref")) {
            String ref = String.valueOf(schema.get("$ref"));
            Map<String, Object> resolved = resolveRef(ref, rootSchema);
            validateNode(value, resolved, rootSchema, path, errors);
            return;
        }

        if (schema.containsKey("oneOf")) {
            List<Object> options = (List<Object>) schema.get("oneOf");
            int matched = 0;
            List<String> firstAttemptErrors = null;
            for (Object opt : options) {
                List<String> subErrors = new ArrayList<>();
                validateNode(value, (Map<String, Object>) opt, rootSchema, path, subErrors);
                if (subErrors.isEmpty()) {
                    matched++;
                } else if (firstAttemptErrors == null) {
                    firstAttemptErrors = subErrors;
                }
            }
            if (matched != 1) {
                errors.add(path + ": expected to match exactly one branch of oneOf (matched=" + matched + ")"
                        + (firstAttemptErrors != null ? "; " + firstAttemptErrors : ""));
            }
            return;
        }

        if (schema.containsKey("enum")) {
            List<Object> allowed = (List<Object>) schema.get("enum");
            boolean found = false;
            for (Object item : allowed) {
                if (jsonEquals(item, value)) {
                    found = true;
                    break;
                }
            }
            if (!found) {
                errors.add(path + ": value " + formatValue(value) + " is not in enum " + allowed);
                return;
            }
        }

        if (schema.containsKey("type")) {
            Object typeSpec = schema.get("type");
            if (!matchesTypeSpec(value, typeSpec)) {
                errors.add(path + ": value " + formatValue(value) + " does not match type " + typeSpec);
                return;
            }
        }

        if (value == null) {
            return;
        }

        if (value instanceof String str) {
            if (schema.containsKey("minLength")) {
                int minLen = ((Number) schema.get("minLength")).intValue();
                if (str.length() < minLen) {
                    errors.add(path + ": string length " + str.length() + " < minLength " + minLen);
                }
            }
        } else if (value instanceof Number num) {
            double d = num.doubleValue();
            if (schema.containsKey("minimum")) {
                double min = ((Number) schema.get("minimum")).doubleValue();
                if (d < min) {
                    errors.add(path + ": number " + d + " < minimum " + min);
                }
            }
            if (schema.containsKey("maximum")) {
                double max = ((Number) schema.get("maximum")).doubleValue();
                if (d > max) {
                    errors.add(path + ": number " + d + " > maximum " + max);
                }
            }
        } else if (value instanceof List<?> list) {
            if (schema.containsKey("minItems")) {
                int minItems = ((Number) schema.get("minItems")).intValue();
                if (list.size() < minItems) {
                    errors.add(path + ": array size " + list.size() + " < minItems " + minItems);
                }
            }
            if (schema.containsKey("maxItems")) {
                int maxItems = ((Number) schema.get("maxItems")).intValue();
                if (list.size() > maxItems) {
                    errors.add(path + ": array size " + list.size() + " > maxItems " + maxItems);
                }
            }
            if (schema.containsKey("items")) {
                Map<String, Object> itemSchema = (Map<String, Object>) schema.get("items");
                for (int i = 0; i < list.size(); i++) {
                    validateNode(list.get(i), itemSchema, rootSchema, path + "[" + i + "]", errors);
                }
            }
        } else if (value instanceof Map<?, ?> rawMap) {
            Map<String, Object> obj = (Map<String, Object>) rawMap;
            if (schema.containsKey("required")) {
                List<Object> reqList = (List<Object>) schema.get("required");
                for (Object reqKey : reqList) {
                    String key = String.valueOf(reqKey);
                    if (!obj.containsKey(key)) {
                        errors.add(path + ": missing required field '" + key + "'");
                    }
                }
            }
            Map<String, Object> props = schema.containsKey("properties")
                    ? (Map<String, Object>) schema.get("properties")
                    : Map.of();
            boolean disallowAdditional = Boolean.FALSE.equals(schema.get("additionalProperties"));
            for (Map.Entry<String, Object> entry : obj.entrySet()) {
                String key = entry.getKey();
                if (props.containsKey(key)) {
                    validateNode(
                            entry.getValue(),
                            (Map<String, Object>) props.get(key),
                            rootSchema,
                            path + "." + key,
                            errors
                    );
                } else if (disallowAdditional) {
                    errors.add(path + ": unexpected additional property '" + key + "'");
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> resolveRef(String ref, Map<String, Object> rootSchema) {
        if (!ref.startsWith("#/")) {
            throw new IllegalArgumentException("Unsupported external $ref: " + ref);
        }
        String[] parts = ref.substring(2).split("/");
        Object current = rootSchema;
        for (String part : parts) {
            if (!(current instanceof Map<?, ?> map) || !map.containsKey(part)) {
                throw new IllegalArgumentException("Unresolved $ref '" + ref + "' at segment '" + part + "'");
            }
            current = map.get(part);
        }
        return (Map<String, Object>) current;
    }

    private boolean matchesTypeSpec(Object value, Object typeSpec) {
        if (typeSpec instanceof String single) {
            return matchesSingleType(value, single);
        }
        if (typeSpec instanceof List<?> list) {
            for (Object item : list) {
                if (matchesSingleType(value, String.valueOf(item))) {
                    return true;
                }
            }
            return false;
        }
        return false;
    }

    private boolean matchesSingleType(Object value, String type) {
        return switch (type) {
            case "null" -> value == null;
            case "string" -> value instanceof String;
            case "boolean" -> value instanceof Boolean;
            case "integer" -> value instanceof Long || value instanceof Integer;
            case "number" -> value instanceof Number;
            case "array" -> value instanceof List<?>;
            case "object" -> value instanceof Map<?, ?>;
            default -> false;
        };
    }

    private boolean jsonEquals(Object a, Object b) {
        if (a == null || b == null) {
            return a == b;
        }
        if (a instanceof Number na && b instanceof Number nb) {
            return Double.compare(na.doubleValue(), nb.doubleValue()) == 0;
        }
        return Objects.equals(a, b);
    }

    private String formatValue(Object v) {
        if (v == null) {
            return "null";
        }
        if (v instanceof String s) {
            return "\"" + s + "\"";
        }
        return String.valueOf(v);
    }
}
