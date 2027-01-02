-- Work package C persistence tables. Added during the C/B integration so AI state survives restarts.
CREATE TABLE teachback_sessions (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    session_id UUID NOT NULL REFERENCES sessions(id) ON DELETE CASCADE,
    knowledge_point_id VARCHAR(128) NOT NULL,
    self_rating INT,
    status VARCHAR(32) NOT NULL,
    state_machine_stage VARCHAR(32) NOT NULL,
    summary_payload JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_teachback_sessions_user ON teachback_sessions(user_id, created_at DESC);

CREATE TABLE teachback_turns (
    id UUID PRIMARY KEY,
    teachback_id UUID NOT NULL REFERENCES teachback_sessions(id) ON DELETE CASCADE,
    turn_index INT NOT NULL,
    role VARCHAR(16) NOT NULL,
    content TEXT NOT NULL,
    question_type VARCHAR(32),
    help_level VARCHAR(16),
    input_mode VARCHAR(16),
    citations JSONB NOT NULL DEFAULT '[]'::jsonb,
    is_final BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (teachback_id, turn_index, role)
);

CREATE TABLE questions (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    session_id UUID NOT NULL REFERENCES sessions(id) ON DELETE CASCADE,
    knowledge_point_id VARCHAR(128) NOT NULL,
    type VARCHAR(32) NOT NULL,
    stem TEXT NOT NULL,
    options JSONB NOT NULL DEFAULT '[]'::jsonb,
    difficulty VARCHAR(16) NOT NULL,
    answer TEXT NOT NULL,
    rubric JSONB NOT NULL,
    citations JSONB NOT NULL DEFAULT '[]'::jsonb,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_questions_user_session ON questions(user_id, session_id, created_at DESC);

CREATE TABLE attempts (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    question_id UUID NOT NULL REFERENCES questions(id) ON DELETE CASCADE,
    knowledge_point_id VARCHAR(128) NOT NULL,
    answer TEXT NOT NULL,
    help_level VARCHAR(16) NOT NULL DEFAULT 'L0',
    result VARCHAR(32) NOT NULL,
    score DOUBLE PRECISION,
    feedback TEXT NOT NULL,
    error_type VARCHAR(32),
    citations JSONB NOT NULL DEFAULT '[]'::jsonb,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_attempts_user ON attempts(user_id, created_at DESC);

-- Deliberately contains only redacted metadata, never prompts, source text or API keys.
CREATE TABLE llm_calls (
    id UUID PRIMARY KEY,
    request_id VARCHAR(64),
    user_id UUID,
    expert VARCHAR(32) NOT NULL,
    prompt_version VARCHAR(16) NOT NULL,
    model VARCHAR(64) NOT NULL,
    mode VARCHAR(32) NOT NULL,
    prompt_tokens INT NOT NULL DEFAULT 0,
    completion_tokens INT NOT NULL DEFAULT 0,
    latency_ms BIGINT NOT NULL DEFAULT 0,
    status VARCHAR(32) NOT NULL,
    error_code VARCHAR(64),
    fallback_reason TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_llm_calls_created ON llm_calls(created_at DESC);
