package com.retell.ai.teachback;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.retell.ai.common.Citation;
import com.retell.ai.common.LlmUsage;

import java.util.List;

/**
 * 《回讲_接口规范_v1.0.md》6.2 ~ 6.4 节回讲接口全部请求与响应 DTO。
 */
public final class TeachbackDtos {

    private TeachbackDtos() {
    }

    public record CreateTeachbackRequest(
            @JsonProperty("session_id") String sessionId,
            @JsonProperty("knowledge_point_id") String knowledgePointId,
            @JsonProperty("self_rating") Integer selfRating
    ) {
    }

    public record TeachbackTurnDto(
            @JsonProperty("id") String id,
            @JsonProperty("role") String role,
            @JsonProperty("content") String content,
            @JsonProperty("question_type") String questionType,
            @JsonProperty("help_level") String helpLevel,
            @JsonProperty("citations") List<Citation> citations,
            @JsonProperty("created_at") String createdAt
    ) {
    }

    public record CreateTeachbackResponse(
            @JsonProperty("teachback_id") String teachbackId,
            @JsonProperty("status") String status,
            @JsonProperty("first_turn") TeachbackTurnDto firstTurn
    ) {
    }

    public record SubmitTurnRequest(
            @JsonProperty("content") String content,
            @JsonProperty("input_mode") String inputMode,
            @JsonProperty("help_level") String helpLevel
    ) {
    }

    public record TurnDonePayload(
            @JsonProperty("user_turn_id") String userTurnId,
            @JsonProperty("assistant_turn_id") String assistantTurnId,
            @JsonProperty("content") String content,
            @JsonProperty("citations") List<Citation> citations,
            @JsonProperty("question_type") String questionType,
            @JsonProperty("help_level") String helpLevel,
            @JsonProperty("is_final") boolean isFinal,
            @JsonProperty("usage") LlmUsage usage
    ) {
    }

    public record NextActionDto(
            @JsonProperty("type") String type,
            @JsonProperty("knowledge_point_id") String knowledgePointId,
            @JsonProperty("text") String text
    ) {
    }

    public record FinishTeachbackResponse(
            @JsonProperty("summary") String summary,
            @JsonProperty("strengths") List<String> strengths,
            @JsonProperty("gaps") List<String> gaps,
            @JsonProperty("next_actions") List<NextActionDto> nextActions,
            @JsonProperty("status") String status
    ) {
    }
}
