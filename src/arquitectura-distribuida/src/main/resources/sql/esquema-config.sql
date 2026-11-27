-- RepositorioConfig (base ami_cod): topologia de la red. Idempotente.
-- Cada sentencia termina en ";" al final de linea.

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

-- Cuentas, roles y zonas (GestorAutenticacion las consulta por IConfigStore).
CREATE TABLE IF NOT EXISTS usuario (
    nombre       text PRIMARY KEY,
    huella_clave text NOT NULL,
    rol          text NOT NULL,
    zonas        text[] NOT NULL
);
