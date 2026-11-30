package co.edu.icesi.ami.monolito.config;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ConfiguracionTest {

    @Test
    void leeElYamlDelModuloYPermiteSobrescribirLaBaseDeDatos() throws IOException {
        Configuracion cfg = Configuracion.cargar(Path.of("config/application.yaml"));
        assertEquals("monolito", cfg.implementacion());
        assertEquals("tcp -h 0.0.0.0 -p 9000", cfg.ingesta().endpoints());
        assertEquals("1", cfg.propiedadesIce().get("Ice.ThreadPool.Server.Size"));
        assertEquals(8.0, cfg.perdidas().umbralCriticoPct());
        assertEquals("America/Bogota", cfg.zonaHoraria().getId());

        Configuracion otra = Configuracion.desdeMapa(Map.of(), Map.of("AMI_DB_URL", "jdbc:postgresql://x:5433/y"));
        assertEquals("jdbc:postgresql://x:5433/y", otra.baseDatos().url());
        assertEquals(5000, otra.consola().pollingMs());
    }
}
