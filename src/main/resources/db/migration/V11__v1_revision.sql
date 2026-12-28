SET LOCAL lock_timeout = '10s';

ALTER TABLE public.app_user
    ADD COLUMN revision BIGINT NOT NULL DEFAULT 0;

ALTER TABLE public.user_category
    ADD COLUMN revision BIGINT NOT NULL DEFAULT 0;

ALTER TABLE public.transaction_entity
    ADD COLUMN revision BIGINT NOT NULL DEFAULT 0;

ALTER TABLE public.user_subscription
    ADD COLUMN revision BIGINT NOT NULL DEFAULT 0;

CREATE INDEX idx_user_category_owner_revision
    ON public.user_category (owner_id, revision);

CREATE INDEX idx_transaction_entity_owner_revision
    ON public.transaction_entity (owner_id, revision);

CREATE INDEX idx_user_subscription_owner_revision
    ON public.user_subscription (owner_id, revision);

WITH numbered AS (
    SELECT owner_id, id, ROW_NUMBER() OVER (PARTITION BY owner_id ORDER BY id) AS rn
    FROM public.user_category
)
UPDATE public.user_category uc
SET revision = n.rn
FROM numbered n
WHERE uc.owner_id = n.owner_id
  AND uc.id = n.id;

UPDATE public.app_user u
SET revision = COALESCE((SELECT MAX(uc.revision) FROM public.user_category uc WHERE uc.owner_id = u.id), 0);

WITH numbered AS (
    SELECT t.id, u.revision + ROW_NUMBER() OVER (PARTITION BY t.owner_id ORDER BY t.id) AS rn
    FROM public.transaction_entity t
    JOIN public.app_user u ON u.id = t.owner_id
    WHERE t.owner_id IS NOT NULL
)
UPDATE public.transaction_entity t
SET revision = n.rn
FROM numbered n
WHERE t.id = n.id;

UPDATE public.app_user u
SET revision = GREATEST(
    u.revision,
    COALESCE((SELECT MAX(t.revision) FROM public.transaction_entity t WHERE t.owner_id = u.id), 0)
);

WITH numbered AS (
    SELECT s.owner_id, s.id, u.revision + ROW_NUMBER() OVER (PARTITION BY s.owner_id ORDER BY s.id) AS rn
    FROM public.user_subscription s
    JOIN public.app_user u ON u.id = s.owner_id
)
UPDATE public.user_subscription s
SET revision = n.rn
FROM numbered n
WHERE s.owner_id = n.owner_id
  AND s.id = n.id;

UPDATE public.app_user u
SET revision = GREATEST(
    u.revision,
    COALESCE((SELECT MAX(s.revision) FROM public.user_subscription s WHERE s.owner_id = u.id), 0)
);

CREATE OR REPLACE FUNCTION public.assign_owner_revision()
RETURNS TRIGGER
LANGUAGE plpgsql
SET search_path = ''
AS $$
BEGIN
    IF NEW.owner_id IS NULL THEN
        NEW.revision := 0;
        RETURN NEW;
    END IF;

    UPDATE public.app_user
    SET revision = revision + 1
    WHERE id = NEW.owner_id
    RETURNING revision INTO NEW.revision;

    IF NOT FOUND THEN
        NEW.revision := 0;
    END IF;

    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_user_category_revision
    BEFORE INSERT OR UPDATE ON public.user_category
    FOR EACH ROW
    EXECUTE FUNCTION public.assign_owner_revision();

CREATE TRIGGER trg_transaction_entity_revision
    BEFORE INSERT OR UPDATE ON public.transaction_entity
    FOR EACH ROW
    EXECUTE FUNCTION public.assign_owner_revision();

CREATE TRIGGER trg_user_subscription_revision
    BEFORE INSERT OR UPDATE ON public.user_subscription
    FOR EACH ROW
    EXECUTE FUNCTION public.assign_owner_revision();
