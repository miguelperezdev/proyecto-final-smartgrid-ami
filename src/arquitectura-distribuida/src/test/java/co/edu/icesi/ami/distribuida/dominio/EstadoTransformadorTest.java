package co.edu.icesi.ami.distribuida.dominio;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class EstadoTransformadorTest {

    private static Lectura lectura(long segundo, CodigoEvento ev, double voltaje) {
        return new Lectura("SM-0001", "T-101", Instant.ofEpochSecond(segundo), voltaje, 1.0, 10.0, ev);
    }

    @Test
    void pasaPorLosEstadosSegunEventosYAlarmas() {
        EstadoTransformador e = EstadoTransformador.inicial("T-101", "MT-01");
        assertEquals(EstadoOperativo.SIN_DATOS, e.estado());

        e = e.conLectura(lectura(100, CodigoEvento.NORMAL, 120), 0);
        assertEquals(EstadoOperativo.NORMAL, e.estado());

        e = e.conLectura(lectura(130, CodigoEvento.VOLTAGE_DIP, 90), 0);
        assertEquals(EstadoOperativo.ALERTA, e.estado());

        e = e.conLectura(lectura(160, CodigoEvento.LAST_GASP, 0), 1);
        assertEquals(EstadoOperativo.CRITICO, e.estado());
        assertEquals(1, e.alarmasAbiertas());

        e = e.conCambioAlarmas(-1);
        assertEquals(0, e.alarmasAbiertas());
        assertEquals(EstadoOperativo.NORMAL, e.estado());
        assertEquals(3, e.lecturas());
    }

    @Test
    void unaLecturaAtrasadaNoPisaLaUltimaFotografia() {
        EstadoTransformador e = EstadoTransformador.inicial("T-101", "MT-01")
                .conLectura(lectura(200, CodigoEvento.NORMAL, 121), 0)
                .conLectura(lectura(100, CodigoEvento.VOLTAGE_DIP, 80), 0);
        assertEquals(Instant.ofEpochSecond(200), e.ultimoTimestamp());
        assertEquals(121, e.ultimoVoltaje(), 1e-9);
        assertEquals(EstadoOperativo.NORMAL, e.estado());
        assertEquals(2, e.lecturas());
    }

    @Test
    void cicloDeAlarmas() {
        assertEquals(true, EstadoAlarma.ABIERTA.puedePasarA(EstadoAlarma.ATENDIDA));
        assertEquals(true, EstadoAlarma.ATENDIDA.puedePasarA(EstadoAlarma.NORMALIZADA));
        assertEquals(false, EstadoAlarma.NORMALIZADA.puedePasarA(EstadoAlarma.ABIERTA));
        assertEquals(false, EstadoAlarma.ATENDIDA.puedePasarA(EstadoAlarma.ABIERTA));
    }

    @Test
    void clasificacionDesdeLaReferencia() {
        assertEquals(Clasificacion.NORMAL, Clasificacion.desdeReferencia("NORMAL (Pérdidas técnicas operativas)"));
        assertEquals(Clasificacion.CRITICO,
                Clasificacion.desdeReferencia("ALTO RIESGO (Pérdidas no técnicas / Fraude severo)"));
    }
}
