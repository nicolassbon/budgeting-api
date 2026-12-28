CREATE TABLE public.user_subscription (
    owner_id BIGINT NOT NULL REFERENCES public.app_user (id) ON DELETE CASCADE,
    id UUID NOT NULL,
    name VARCHAR(40) NOT NULL,
    service VARCHAR(20) NOT NULL,
    account VARCHAR(40) NOT NULL,
    note VARCHAR(200) NOT NULL,
    plans JSONB NOT NULL,
    created DATE NOT NULL,
    ended BOOLEAN NOT NULL DEFAULT FALSE,
    deleted BOOLEAN NOT NULL DEFAULT FALSE,
    updated_at BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT pk_user_subscription PRIMARY KEY (owner_id, id)
);

ALTER TABLE public.user_subscription ENABLE ROW LEVEL SECURITY;
