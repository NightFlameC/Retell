package com.retell.ai.quiz;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.retell.ai.common.Citation;
import com.retell.ai.port.MasteryPort;

import java.util.List;

/**
 * 《回讲_接口规范_v1.0.md》6.5 & 6.6 节出题与作答评分 DTO。
 * 注意：PublicQuestionDto 严禁包含 answer 与 rubric 字段！
 */
public final class QuizDtos {

    private QuizDtos() {
    }

    public record GenerateQuestionsRequest(
            @JsonProperty("session_id") String sessionId,
            @JsonProperty("knowledge_point_id") String knowledgePointId,
            @JsonProperty("count") Integer count,
            @JsonProperty("type") String type,
            @JsonProperty("difficulty") String difficulty
    ) {
    }

    public record PublicQuestionDto(
            @JsonProperty("id") String id,
            @JsonProperty("type") String type,
            @JsonProperty("stem") String stem,
            @JsonProperty("options") List<String> options,
            @JsonProperty("difficulty") String difficulty,
            @JsonProperty("knowledge_point_id") String knowledgePointId,
            @JsonProperty("citations") List<Citation> citations
    ) {
    }

    public record GenerateQuestionsResponse(
            @JsonProperty("questions") List<PublicQuestionDto> questions
    ) {
    }

    public record SubmitAttemptRequest(
            @JsonProperty("question_id") String questionId,
            @JsonProperty("answer") String answer,
            @JsonProperty("help_level") String helpLevel
    ) {
    }

    public record SubmitAttemptResponse(
            @JsonProperty("attempt_id") String attemptId,
            @JsonProperty("question_id") String questionId,
            @JsonProperty("result") String result,
            @JsonProperty("score") Double score,
            @JsonProperty("feedback") String feedback,
            @JsonProperty("error_type") String errorType,
            @JsonProperty("citations") List<Citation> citations,
            @JsonProperty("mastery") MasteryPort.MasterySnapshot mastery
    ) {
    }
}
