package co.edu.icesi.ami.distribuida.analitica;

import static org.junit.jupiter.api.Assertions.assertEquals;

import co.edu.icesi.ami.distribuida.Fixtures;
import co.edu.icesi.ami.distribuida.dominio.BalanceCircuito;
import co.edu.icesi.ami.distribuida.dominio.BalanceMensual;
import co.edu.icesi.ami.distribuida.dominio.Clasificacion;
import co.edu.icesi.ami.distribuida.dominio.CodigoEvento;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AcumuladorBalanceTest {

    private AcumuladorBalance acumulador;

    @BeforeEach
    void preparar() {
        acumulador = new AcumuladorBalance(Fixtures.catalogo());
        // T-101 en enero: inyecta 100 kWh, clientes registran 60 + 37 = 97 -> 3 % de perdidas.
        lecturas("MACRO-T-101", 1, 1000, 1050, 1100);
        lecturas("SM-0001", 1, 500, 530, 560);
        lecturas("SM-0002", 1, 200, 237);
        // T-102 en enero: inyecta 200 kWh, clientes registran 100 + 60 = 160 -> 20 % de perdidas.
        lecturas("MACRO-T-102", 1, 0, 200);
        lecturas("SM-0003", 1, 10, 110);
        lecturas("SM-0004", 1, 0, 60);
        // T-101 en febrero: 3 % pero con una alarma TAMPER.
        lecturas("MACRO-T-101", 2, 1100, 1200);
        lecturas("SM-0001", 2, 560, 600);
        acumulador.registrar("SM-0002", 2025, 2, 237, CodigoEvento.TAMPER);
        acumulador.registrar("SM-0002", 2025, 2, 294, CodigoEvento.NORMAL);
    }

    private void lecturas(String medidor, int mes, double... energias) {
        for (double e : energias) {
            acumulador.registrar(medidor, 2025, mes, e, CodigoEvento.NORMAL);
        }
    }

    @Test
    void calculaEnergiaComoMaximoMenosMinimoYSeparaMacromedidor() {
        List<BalanceMensual> bs = acumulador.balancesPorTransformador(new ClasificacionPorUmbral(8.0));
        assertEquals(3, bs.size());

        BalanceMensual t101 = bs.get(0);
        assertEquals("T-101", t101.transformerId());
        assertEquals(1, t101.mes());
        assertEquals(100.0, t101.energiaInyectadaKwh(), 1e-9);
        assertEquals(97.0, t101.energiaRegistradaKwh(), 1e-9);
        assertEquals(3.0, t101.porcentajePerdidas(), 1e-9);
        assertEquals(Clasificacion.NORMAL, t101.clasificacion());

        BalanceMensual t102 = bs.get(1);
        assertEquals("T-102", t102.transformerId());
        assertEquals(20.0, t102.porcentajePerdidas(), 1e-9);
        assertEquals(Clasificacion.CRITICO, t102.clasificacion());
    }

    @Test
    void cuentaAlarmasTamperPorTransformadorYMes() {
        BalanceMensual feb = acumulador.balancesPorTransformador(new ClasificacionPorUmbral(8.0)).get(2);
        assertEquals(2, feb.mes());
        assertEquals(1, feb.alarmasTamper());
        assertEquals(3.0, feb.porcentajePerdidas(), 1e-9);
        assertEquals(Clasificacion.NORMAL, feb.clasificacion());
    }

    @Test
    void laEstrategiaConAlarmaMarcaCriticoAunqueElPorcentajeSeaNormal() {
        BalanceMensual feb = acumulador.balancesPorTransformador(new ClasificacionPorUmbralYAlarma(8.0)).get(2);
        assertEquals(Clasificacion.CRITICO, feb.clasificacion());
    }

    @Test
    void agregaPorCircuitoYMarcaCriticoSiAlgunTransformadorLoEs() {
        List<BalanceMensual> bs = acumulador.balancesPorTransformador(new ClasificacionPorUmbral(8.0));
        List<BalanceCircuito> cs = AcumuladorBalance.agregarPorCircuito(bs, 8.0);
        assertEquals(2, cs.size());
        BalanceCircuito enero = cs.get(0);
        assertEquals(300.0, enero.energiaInyectadaKwh(), 1e-9);
        assertEquals(257.0, enero.energiaRegistradaKwh(), 1e-9);
        assertEquals(2, enero.transformadores());
        assertEquals(1, enero.transformadoresCriticos());
        assertEquals(Clasificacion.CRITICO, enero.clasificacion());
        assertEquals(Clasificacion.NORMAL, cs.get(1).clasificacion());
    }

    @Test
    void omiteMesesSinMacromedidor() {
        AcumuladorBalance a = new AcumuladorBalance(Fixtures.catalogo());
        a.registrar("SM-0001", 2025, 3, 10, CodigoEvento.NORMAL);
        a.registrar("SM-0001", 2025, 3, 20, CodigoEvento.NORMAL);
        assertEquals(0, a.balancesPorTransformador(new ClasificacionPorUmbral(8.0)).size());
    }

    @Test
    void fabricaDeEstrategias() {
        assertEquals("umbral", EstrategiaClasificacion.desde("umbral", 8).nombre());
        assertEquals("umbral_y_alarma", EstrategiaClasificacion.desde("UMBRAL_Y_ALARMA", 8).nombre());
    }
}
