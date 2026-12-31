package com.retell.ai.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 工作包 C（AI 编排与智能体）统一配置项。
 * 同时兼容 Spring 配置属性（retell.ai.*）与接口规范 9.2 定义的环境变量。
 */
@ConfigurationProperties(prefix = "retell.ai")
public class AiProperties {

    private String llmMode = envOrDefault("LLM_MODE", "mock");
    private String deepseekApiKey = envOrDefault("DEEPSEEK_API_KEY", "");
    private String deepseekBaseUrl = envOrDefault("DEEPSEEK_BASE_URL", "https://api.deepseek.com");
    private String modelFast = envOrDefault("DEEPSEEK_MODEL_FAST", "deepseek-flash");
    private String modelPro = envOrDefault("DEEPSEEK_MODEL_PRO", "deepseek-v4-pro");

    private int onlineTimeoutSeconds = 60;
    private int offlineTimeoutSeconds = 180;
    private int sseHeartbeatSeconds = 15;
    private int maxRetries = 3;
    private long retryInitialBackoffMs = 300L;

    private int circuitBreakerFailureThreshold = 5;
    private int circuitBreakerOpenSeconds = 60;

    private int rateLimitPerMinute = 30;
    private int rateLimitPerDay = 500;

    /**
     * 初赛黄金路径策略：live 调用失败时是否允许自动降级到 mock（默认开启并记录原因到 llm_calls）。
     */
    private boolean fallbackToMock = true;

    private int teachbackMaxTurns = 8;
    private int ragTopK = 5;

    private String mockFixturesPath = "packages/contracts/fixtures/mock_llm_responses.json";
    private String schemasDir = "packages/contracts/schemas";
    private String promptVersion = envOrDefault("RETELL_AI_PROMPT_VERSION", "v1");

    private boolean seedDemo = Boolean.parseBoolean(envOrDefault("SEED_DEMO", "true"));
    private boolean allowAnonymousDemo = false;

    private static String envOrDefault(String key, String fallback) {
        String val = System.getenv(key);
        return (val != null && !val.isBlank()) ? val.trim() : fallback;
    }

    public boolean isLiveMode() {
        return "live".equalsIgnoreCase(llmMode);
    }

    public String getLlmMode() {
        return llmMode;
    }

    public void setLlmMode(String llmMode) {
        this.llmMode = llmMode;
    }

    public String getDeepseekApiKey() {
        return deepseekApiKey;
    }

    public void setDeepseekApiKey(String deepseekApiKey) {
        this.deepseekApiKey = deepseekApiKey;
    }

    public String getDeepseekBaseUrl() {
        return deepseekBaseUrl;
    }

    public void setDeepseekBaseUrl(String deepseekBaseUrl) {
        this.deepseekBaseUrl = deepseekBaseUrl;
    }

    public String getModelFast() {
        return modelFast;
    }

    public void setModelFast(String modelFast) {
        this.modelFast = modelFast;
    }

    public String getModelPro() {
        return modelPro;
    }

    public void setModelPro(String modelPro) {
        this.modelPro = modelPro;
    }

    public int getOnlineTimeoutSeconds() {
        return onlineTimeoutSeconds;
    }

    public void setOnlineTimeoutSeconds(int onlineTimeoutSeconds) {
        this.onlineTimeoutSeconds = onlineTimeoutSeconds;
    }

    public int getOfflineTimeoutSeconds() {
        return offlineTimeoutSeconds;
    }

    public void setOfflineTimeoutSeconds(int offlineTimeoutSeconds) {
        this.offlineTimeoutSeconds = offlineTimeoutSeconds;
    }

    public int getSseHeartbeatSeconds() {
        return sseHeartbeatSeconds;
    }

    public void setSseHeartbeatSeconds(int sseHeartbeatSeconds) {
        this.sseHeartbeatSeconds = sseHeartbeatSeconds;
    }

    public int getMaxRetries() {
        return maxRetries;
    }

    public void setMaxRetries(int maxRetries) {
        this.maxRetries = maxRetries;
    }

    public long getRetryInitialBackoffMs() {
        return retryInitialBackoffMs;
    }

    public void setRetryInitialBackoffMs(long retryInitialBackoffMs) {
        this.retryInitialBackoffMs = retryInitialBackoffMs;
    }

    public int getCircuitBreakerFailureThreshold() {
        return circuitBreakerFailureThreshold;
    }

    public void setCircuitBreakerFailureThreshold(int circuitBreakerFailureThreshold) {
        this.circuitBreakerFailureThreshold = circuitBreakerFailureThreshold;
    }

    public int getCircuitBreakerOpenSeconds() {
        return circuitBreakerOpenSeconds;
    }

    public void setCircuitBreakerOpenSeconds(int circuitBreakerOpenSeconds) {
        this.circuitBreakerOpenSeconds = circuitBreakerOpenSeconds;
    }

    public int getRateLimitPerMinute() {
        return rateLimitPerMinute;
    }

    public void setRateLimitPerMinute(int rateLimitPerMinute) {
        this.rateLimitPerMinute = rateLimitPerMinute;
    }

    public int getRateLimitPerDay() {
        return rateLimitPerDay;
    }

    public void setRateLimitPerDay(int rateLimitPerDay) {
        this.rateLimitPerDay = rateLimitPerDay;
    }

    public boolean isFallbackToMock() {
        return fallbackToMock;
    }

    public void setFallbackToMock(boolean fallbackToMock) {
        this.fallbackToMock = fallbackToMock;
    }

    public int getTeachbackMaxTurns() {
        return teachbackMaxTurns;
    }

    public void setTeachbackMaxTurns(int teachbackMaxTurns) {
        this.teachbackMaxTurns = teachbackMaxTurns;
    }

    public int getRagTopK() {
        return ragTopK;
    }

    public void setRagTopK(int ragTopK) {
        this.ragTopK = ragTopK;
    }

    public String getMockFixturesPath() {
        return mockFixturesPath;
    }

    public void setMockFixturesPath(String mockFixturesPath) {
        this.mockFixturesPath = mockFixturesPath;
    }

    public String getSchemasDir() {
        return schemasDir;
    }

    public void setSchemasDir(String schemasDir) {
        this.schemasDir = schemasDir;
    }

    public String getPromptVersion() {
        return promptVersion;
    }

    public void setPromptVersion(String promptVersion) {
        this.promptVersion = (promptVersion == null || promptVersion.isBlank()) ? "v1" : promptVersion.trim();
    }

    public boolean isSeedDemo() {
        return seedDemo;
    }

    public void setSeedDemo(boolean seedDemo) {
        this.seedDemo = seedDemo;
    }

    public boolean isAllowAnonymousDemo() {
        return allowAnonymousDemo;
    }

    public void setAllowAnonymousDemo(boolean allowAnonymousDemo) {
        this.allowAnonymousDemo = allowAnonymousDemo;
    }
}
