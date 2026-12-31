package com.retell.ai.common.json;

import java.util.Map;

/**
 * 容器化打包运行时的兜底 Schema（与 packages/contracts/schemas/ai-*.json 保持一致）。
 */
final class BuiltinAiSchemas {

    private static final String CITATION_DEF = """
            {
              "type": "object",
              "additionalProperties": false,
              "required": ["asset_id", "quote"],
              "properties": {
                "chunk_id": { "type": ["string", "null"] },
                "asset_id": { "type": "string", "minLength": 1 },
                "segment_id": { "type": ["string", "null"] },
                "page": { "type": ["integer", "null"], "minimum": 1 },
                "start_ms": { "type": ["integer", "null"], "minimum": 0 },
                "end_ms": { "type": ["integer", "null"], "minimum": 0 },
                "quote": { "type": "string", "minLength": 1 }
              }
            }
            """;

    private static final Map<String, String> SCHEMAS = Map.of(
            "ai-qa.json", """
                    {
                      "type": "object",
                      "additionalProperties": false,
                      "required": ["content", "citations", "unsupported"],
                      "properties": {
                        "content": { "type": "string", "minLength": 1 },
                        "unsupported": { "type": "boolean" },
                        "citations": { "type": "array", "items": { "$ref": "#/$defs/citation" } }
                      },
                      "$defs": { "citation": %s }
                    }
                    """.formatted(CITATION_DEF),
            "ai-teachback.json", """
                    {
                      "oneOf": [
                        { "$ref": "#/$defs/turnOutput" },
                        { "$ref": "#/$defs/summaryOutput" }
                      ],
                      "$defs": {
                        "citation": %s,
                        "turnOutput": {
                          "type": "object",
                          "additionalProperties": false,
                          "required": ["content", "question_type", "help_level", "citations", "is_final"],
                          "properties": {
                            "content": { "type": "string", "minLength": 1 },
                            "question_type": { "type": "string", "enum": ["EXPLAIN", "HINT", "EXAMPLE", "BOUNDARY", "EVIDENCE", "CORRECT", "TRANSFER"] },
                            "help_level": { "type": "string", "enum": ["L0", "L1", "L2", "L3"] },
                            "citations": { "type": "array", "items": { "$ref": "#/$defs/citation" } },
                            "is_final": { "type": "boolean" }
                          }
                        },
                        "summaryOutput": {
                          "type": "object",
                          "additionalProperties": false,
                          "required": ["summary", "strengths", "gaps", "next_actions"],
                          "properties": {
                            "summary": { "type": "string", "minLength": 1 },
                            "strengths": { "type": "array", "items": { "type": "string", "minLength": 1 } },
                            "gaps": { "type": "array", "items": { "type": "string", "minLength": 1 } },
                            "next_actions": {
                              "type": "array",
                              "items": {
                                "type": "object",
                                "additionalProperties": false,
                                "required": ["type", "knowledge_point_id", "text"],
                                "properties": {
                                  "type": { "type": "string", "enum": ["REVIEW", "QUIZ", "RETEACH", "READ_EVIDENCE"] },
                                  "knowledge_point_id": { "type": "string", "minLength": 1 },
                                  "text": { "type": "string", "minLength": 1 }
                                }
                              }
                            }
                          }
                        }
                      }
                    }
                    """.formatted(CITATION_DEF),
            "ai-question.json", """
                    {
                      "type": "object",
                      "additionalProperties": false,
                      "required": ["questions"],
                      "properties": {
                        "questions": {
                          "type": "array",
                          "minItems": 1,
                          "maxItems": 2,
                          "items": {
                            "type": "object",
                            "additionalProperties": false,
                            "required": ["type", "stem", "options", "difficulty", "knowledge_point_id", "answer", "rubric", "citations"],
                            "properties": {
                              "type": { "type": "string", "enum": ["ISOMORPHIC", "TRANSFER"] },
                              "stem": { "type": "string", "minLength": 1 },
                              "options": { "type": "array", "items": { "type": "string" } },
                              "difficulty": { "type": "string", "enum": ["EASY", "MEDIUM", "HARD"] },
                              "knowledge_point_id": { "type": "string", "minLength": 1 },
                              "answer": { "type": "string", "minLength": 1 },
                              "rubric": {
                                "type": "array",
                                "minItems": 1,
                                "items": {
                                  "type": "object",
                                  "additionalProperties": false,
                                  "required": ["criterion", "weight"],
                                  "properties": {
                                    "criterion": { "type": "string", "minLength": 1 },
                                    "weight": { "type": "number", "minimum": 0, "maximum": 1 }
                                  }
                                }
                              },
                              "citations": { "type": "array", "items": { "$ref": "#/$defs/citation" } }
                            }
                          }
                        }
                      },
                      "$defs": { "citation": %s }
                    }
                    """.formatted(CITATION_DEF),
            "ai-attempt.json", """
                    {
                      "type": "object",
                      "additionalProperties": false,
                      "required": ["result", "score", "feedback", "error_type", "citations"],
                      "properties": {
                        "result": { "type": "string", "enum": ["CORRECT", "PARTIAL", "INCORRECT", "UNCERTAIN"] },
                        "score": { "type": ["number", "null"], "minimum": 0, "maximum": 1 },
                        "feedback": { "type": "string", "minLength": 1 },
                        "error_type": { "type": ["string", "null"], "enum": ["PROCEDURE", "CONCEPT", "PREREQUISITE", "READING", "CALCULATION", "EXPRESSION", null] },
                        "citations": { "type": "array", "items": { "$ref": "#/$defs/citation" } }
                      },
                      "$defs": { "citation": %s }
                    }
                    """.formatted(CITATION_DEF),
            "ai-recap.json", """
                    {
                      "type": "object",
                      "additionalProperties": false,
                      "required": ["title", "summary", "key_points", "formulas", "unresolved", "findings"],
                      "properties": {
                        "title": { "type": "string", "minLength": 1 },
                        "summary": { "type": "string", "minLength": 1 },
                        "key_points": {
                          "type": "array",
                          "items": {
                            "type": "object",
                            "additionalProperties": false,
                            "required": ["id", "title", "summary", "citations"],
                            "properties": {
                              "id": { "type": "string", "minLength": 1 },
                              "title": { "type": "string", "minLength": 1 },
                              "summary": { "type": "string", "minLength": 1 },
                              "citations": { "type": "array", "items": { "$ref": "#/$defs/citation" } }
                            }
                          }
                        },
                        "formulas": {
                          "type": "array",
                          "items": {
                            "type": "object",
                            "additionalProperties": false,
                            "required": ["id", "text", "citations"],
                            "properties": {
                              "id": { "type": "string", "minLength": 1 },
                              "text": { "type": "string", "minLength": 1 },
                              "citations": { "type": "array", "items": { "$ref": "#/$defs/citation" } }
                            }
                          }
                        },
                        "unresolved": {
                          "type": "array",
                          "items": {
                            "type": "object",
                            "additionalProperties": false,
                            "required": ["id", "question", "citations"],
                            "properties": {
                              "id": { "type": "string", "minLength": 1 },
                              "question": { "type": "string", "minLength": 1 },
                              "citations": { "type": "array", "items": { "$ref": "#/$defs/citation" } }
                            }
                          }
                        },
                        "findings": {
                          "type": "array",
                          "items": {
                            "type": "object",
                            "additionalProperties": false,
                            "required": ["type", "title", "description", "evidence"],
                            "properties": {
                              "type": { "type": "string", "enum": ["CONFLICT", "GAP", "UNCERTAIN"] },
                              "title": { "type": "string", "minLength": 1 },
                              "description": { "type": "string", "minLength": 1 },
                              "evidence": { "type": "array", "items": { "$ref": "#/$defs/citation" } }
                            }
                          }
                        }
                      },
                      "$defs": { "citation": %s }
                    }
                    """.formatted(CITATION_DEF)
    );

    private BuiltinAiSchemas() {
    }

    static String get(String name) {
        return SCHEMAS.get(name);
    }
}
