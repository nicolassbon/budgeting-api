CREATE TABLE public.sync_change (
    owner_id BIGINT NOT NULL REFERENCES public.app_user (id) ON DELETE CASCADE,
    change_id UUID NOT NULL,
    kind VARCHAR(16),
    record_id VARCHAR(64),
    status VARCHAR(16) NOT NULL,
    reason VARCHAR(255),
    PRIMARY KEY (owner_id, change_id)
);

ALTER TABLE public.sync_change ENABLE ROW LEVEL SECURITY;
