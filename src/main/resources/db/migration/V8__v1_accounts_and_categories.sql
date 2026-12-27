ALTER TABLE public.app_user
    ADD COLUMN sub UUID;

ALTER TABLE public.app_user
    ADD CONSTRAINT uq_app_user_sub UNIQUE (sub);

CREATE TABLE public.user_category (
    owner_id BIGINT NOT NULL REFERENCES public.app_user (id) ON DELETE CASCADE,
    id VARCHAR(64) NOT NULL,
    name VARCHAR(40) NOT NULL,
    deleted BOOLEAN NOT NULL DEFAULT FALSE,
    updated_at BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT pk_user_category PRIMARY KEY (owner_id, id)
);

ALTER TABLE public.user_category ENABLE ROW LEVEL SECURITY;

INSERT INTO public.user_category (owner_id, id, name, deleted, updated_at)
SELECT u.id, c.id, c.name, FALSE, 0
FROM public.app_user u
CROSS JOIN (
    VALUES
        ('comida', 'Comida'),
        ('supermercado', 'Supermercado'),
        ('farmacia', 'Farmacia'),
        ('ropa', 'Ropa'),
        ('transporte', 'Transporte'),
        ('vivienda', 'Vivienda'),
        ('hogar', 'Hogar'),
        ('servicios', 'Servicios'),
        ('entretenimiento', 'Entretenimiento'),
        ('educacion', 'Educación'),
        ('salud', 'Salud'),
        ('cuidado-personal', 'Cuidado personal'),
        ('mascotas', 'Mascotas'),
        ('suscripciones', 'Suscripciones'),
        ('regalos', 'Regalos'),
        ('impuestos', 'Impuestos'),
        ('deudas', 'Deudas'),
        ('otros', 'Otros')
) AS c(id, name);
