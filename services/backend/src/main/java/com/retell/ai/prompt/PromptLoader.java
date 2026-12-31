package com.retell.ai.prompt;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 从 classpath:prompts/{expert}/{version}.md 加载并缓存版本化 Prompt 模板。
 */
public class PromptLoader {

    private final String defaultVersion;
    private final Map<String, PromptTemplate> cache = new ConcurrentHashMap<>();

    public PromptLoader() {
        this("v1");
    }

    public PromptLoader(String defaultVersion) {
        this.defaultVersion = (defaultVersion == null || defaultVersion.isBlank()) ? "v1" : defaultVersion.trim();
    }

    public PromptTemplate load(String expert) {
        return load(expert, defaultVersion);
    }

    public PromptTemplate load(String expert, String version) {
        String normExpert = expert.trim().toLowerCase();
        String normVersion = (version == null || version.isBlank()) ? defaultVersion : version.trim();
        String key = normExpert + ":" + normVersion;
        return cache.computeIfAbsent(key, k -> readTemplate(normExpert, normVersion));
    }

    private PromptTemplate readTemplate(String expert, String version) {
        String resourcePath = "prompts/" + expert + "/" + version + ".md";
        String content = tryReadClasspath(resourcePath);
        if (content == null) {
            content = tryReadFilesystem(resourcePath);
        }
        if (content == null) {
            throw new IllegalStateException("Prompt template not found: " + resourcePath);
        }
        String body = stripFrontmatter(content);
        return new PromptTemplate(expert, version, body);
    }

    private String tryReadClasspath(String resourcePath) {
        ClassLoader cl = Thread.currentThread().getContextClassLoader();
        if (cl == null) {
            cl = PromptLoader.class.getClassLoader();
        }
        try (InputStream in = cl.getResourceAsStream(resourcePath)) {
            if (in != null) {
                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
        } catch (IOException ignored) {
            // fallback to filesystem
        }
        return null;
    }

    private String tryReadFilesystem(String resourcePath) {
        List<Path> candidates = List.of(
                Path.of("src", "main", "resources").resolve(resourcePath),
                Path.of("services", "backend", "src", "main", "resources").resolve(resourcePath)
        );
        for (Path p : candidates) {
            if (Files.isRegularFile(p)) {
                try {
                    return Files.readString(p, StandardCharsets.UTF_8);
                } catch (IOException ignored) {
                    // try next
                }
            }
        }
        return null;
    }

    private static String stripFrontmatter(String raw) {
        String trimmed = raw.stripLeading();
        if (!trimmed.startsWith("---")) {
            return raw.trim();
        }
        int firstNewline = trimmed.indexOf('\n');
        if (firstNewline < 0) {
            return raw.trim();
        }
        int secondFence = trimmed.indexOf("\n---", firstNewline);
        if (secondFence < 0) {
            return raw.trim();
        }
        int bodyStart = trimmed.indexOf('\n', secondFence + 4);
        if (bodyStart < 0) {
            return "";
        }
        return trimmed.substring(bodyStart + 1).trim();
    }
}
