-- Esquema del monolito base (PostgreSQL 16 o superior).
-- Idempotente: se puede ejecutar varias veces. Cada sentencia termina en ";" al final de linea.

CREATE TABLE IF NOT EXISTS circuito (
    circuit_id      text PRIMARY KEY,
    nombre          text NOT NULL,
    subestacion_id  text,
    zona            text NOT NULL,
    tension_kv      double precision
);

CREATE TABLE IF NOT EXISTS transformador (
    transformer_id  text PRIMARY KEY,
    circuit_id      text NOT NULL REFERENCES circuito (circuit_id),
    macromedidor_id text NOT NULL UNIQUE,
    capacidad_kva   double precision,
    latitud         double precision,
    longitud        double precision,
    barrio          text
);

-- Medidores de clientes y macromedidores en la misma tabla (es_macromedidor los separa).
CREATE TABLE IF NOT EXISTS medidor (
    meter_id        text PRIMARY KEY,
    transformer_id  text NOT NULL REFERENCES transformador (transformer_id),
    tipo_usuario    text,
    estrato         smallint,
    latitud         double precision,
    longitud        double precision,
    es_macromedidor boolean NOT NULL
);

-- Dataset historico de un ano. Sin clave primaria ni indices: se carga con COPY y el balance
-- del monolito la recorre completa de forma secuencial, asi que un indice no se usaria.
-- No se particiona: el particionado por mes es una decision de la arquitectura distribuida.
CREATE TABLE IF NOT EXISTS lectura_historica (
    meter_id        text NOT NULL,
    transformer_id  text NOT NULL,
    ts              timestamptz NOT NULL,
    voltaje_rms     real,
    potencia_kw     real,
    energia_kwh     double precision NOT NULL,
    codigo_evento   smallint NOT NULL
);

-- Lecturas que llegan en tiempo real desde el simulador. La clave primaria es la idempotencia.
CREATE TABLE IF NOT EXISTS lectura_tiempo_real (
    meter_id        text NOT NULL REFERENCES medidor (meter_id),
    transformer_id  text NOT NULL,
    ts              timestamptz NOT NULL,
    voltaje_rms     real,
    potencia_kw     real,
    energia_kwh     double precision NOT NULL,
    codigo_evento   smallint NOT NULL,
    recibido_en     timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (meter_id, ts)
);

CREATE TABLE IF NOT EXISTS alarma (
    id              bigserial PRIMARY KEY,
    meter_id        text NOT NULL,
    transformer_id  text NOT NULL,
    circuit_id      text NOT NULL,
    ts              timestamptz NOT NULL,
    codigo_evento   smallint NOT NULL,
    estado          text NOT NULL DEFAULT 'ABIERTA'
                    CHECK (estado IN ('ABIERTA', 'ATENDIDA', 'NORMALIZADA')),
    abierta_en      timestamptz NOT NULL DEFAULT now(),
    cerrada_en      timestamptz,
    UNIQUE (meter_id, ts, codigo_evento)
);

CREATE INDEX IF NOT EXISTS alarma_estado_idx ON alarma (estado, circuit_id);

CREATE TABLE IF NOT EXISTS estado_transformador (
    transformer_id   text PRIMARY KEY REFERENCES transformador (transformer_id),
    circuit_id       text NOT NULL,
    ultimo_ts        timestamptz,
    ultimo_voltaje   double precision,
    ultima_potencia  double precision,
    ultimo_evento    smallint,
    lecturas         bigint NOT NULL DEFAULT 0,
    alarmas_abiertas integer NOT NULL DEFAULT 0,
    estado           text NOT NULL DEFAULT 'SIN_DATOS'
);

CREATE TABLE IF NOT EXISTS corrida_balance (
    id_corrida      bigserial PRIMARY KEY,
    implementacion  text NOT NULL,
    estrategia      text NOT NULL,
    umbral_pct      double precision NOT NULL,
    anio            integer,
    inicio          timestamptz NOT NULL,
    fin             timestamptz,
    filas_leidas    bigint,
    duracion_ms     bigint
);

CREATE TABLE IF NOT EXISTS balance_mensual (
    id_corrida             bigint NOT NULL REFERENCES corrida_balance (id_corrida) ON DELETE CASCADE,
    anio                   integer NOT NULL,
    mes                    integer NOT NULL,
    transformer_id         text NOT NULL,
    circuit_id             text NOT NULL,
    energia_inyectada_kwh  double precision NOT NULL,
    energia_registrada_kwh double precision NOT NULL,
    perdidas_kwh           double precision NOT NULL,
    porcentaje_perdidas    double precision NOT NULL,
    alarmas_tamper         integer NOT NULL,
    clasificacion          text NOT NULL,
    PRIMARY KEY (id_corrida, anio, mes, transformer_id)
);

CREATE TABLE IF NOT EXISTS balance_circuito (
    id_corrida               bigint NOT NULL REFERENCES corrida_balance (id_corrida) ON DELETE CASCADE,
    anio                     integer NOT NULL,
    mes                      integer NOT NULL,
    circuit_id               text NOT NULL,
    energia_inyectada_kwh    double precision NOT NULL,
    energia_registrada_kwh   double precision NOT NULL,
    perdidas_kwh             double precision NOT NULL,
    porcentaje_perdidas      double precision NOT NULL,
    transformadores          integer NOT NULL,
    transformadores_criticos integer NOT NULL,
    clasificacion            text NOT NULL,
    PRIMARY KEY (id_corrida, anio, mes, circuit_id)
);
