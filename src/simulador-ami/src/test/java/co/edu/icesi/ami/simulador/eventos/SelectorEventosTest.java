package co.edu.icesi.ami.simulador.eventos;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import co.edu.icesi.ami.simulador.config.ConfiguracionSimulador.Evento;
import java.util.EnumMap;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

class SelectorEventosTest {

    @Test
    void respetaLasProbabilidadesAproximadamente() {
        Random azar = new Random(42);
        SelectorEventos s = new SelectorEventos(Map.of(Evento.VOLTAGE_DIP, 0.1), Map.of(), 0, 1000, azar);
        Map<Evento, Integer> conteo = new EnumMap<>(Evento.class);
        for (int i = 0; i < 100_000; i++) {
            conteo.merge(s.aleatorio(azar), 1, Integer::sum);
        }
        int dips = conteo.getOrDefault(Evento.VOLTAGE_DIP, 0);
        assertTrue(dips > 9_000 && dips < 11_000, "VOLTAGE_DIP " + dips);
    }

    @Test
    void entregaTodosLosForzadosCuandoLlegaSuInstante() {
        SelectorEventos s = new SelectorEventos(Map.of(), Map.of(Evento.LAST_GASP, 3), 1000, 10_000, new Random(7));
        assertNull(s.tomarForzado(999));
        int tomados = 0;
        while (s.tomarForzado(20_000) != null) {
            tomados++;
        }
        assertEquals(3, tomados);
    }

    @Test
    void rechazaProbabilidadesQueSumanMasDeUno() {
        assertThrows(IllegalArgumentException.class, () -> new SelectorEventos(
                Map.of(Evento.TAMPER, 0.7, Evento.OVERLOAD, 0.5), Map.of(), 0, 1, new Random()));
    }
}
