package co.edu.icesi.ami.distribuida.analitica;

import co.edu.icesi.ami.distribuida.dominio.BalanceMensual;
import co.edu.icesi.ami.distribuida.dominio.Clasificacion;
import co.edu.icesi.ami.distribuida.util.LectorCsv;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Compara un balance calculado con balance_mensual_referencia.csv.
 *
 * Una fila es correcta si las energias inyectada y registrada difieren menos que la tolerancia relativa
 * (0.01 % por defecto) y la clasificacion coincide. Solo se validan los meses presentes en el calculo,
 * para poder validar una muestra de un solo mes contra la referencia completa.
 */
public final class ValidadorContraReferencia {

    public record Referencia(int mes, String circuitId, String transformerId, double inyectada, double registrada,
            double porcentaje, Clasificacion clasificacion) {
    }

    public record Comparacion(Referencia referencia, BalanceMensual calculado, double difInyectadaPct,
            double difRegistradaPct, double difPorcentajePuntos, boolean correcta, String motivo) {
    }

    public record Informe(List<Comparacion> comparaciones, int omitidas, double toleranciaPct) {

        public long correctas() {
            return comparaciones.stream().filter(Comparacion::correcta).count();
        }

        public boolean aprobado() {
            return !comparaciones.isEmpty() && correctas() == comparaciones.size();
        }

        public double maxAbs(java.util.function.ToDoubleFunction<Comparacion> f) {
            return comparaciones.stream().filter(c -> c.calculado() != null)
                    .mapToDouble(c -> Math.abs(f.applyAsDouble(c))).max().orElse(0);
        }
    }

    private ValidadorContraReferencia() {
    }

    public static List<Referencia> leerReferencia(Path archivo) throws IOException {
        List<Referencia> lista = new ArrayList<>();
        for (Map<String, String> f : LectorCsv.leer(archivo)) {
            lista.add(new Referencia(
                    Integer.parseInt(f.get("mes")),
                    f.get("circuit_id"),
                    f.get("transformer_id"),
                    Double.parseDouble(f.get("energia_inyectada_kwh")),
                    Double.parseDouble(f.get("energia_registrada_medidores_kwh")),
                    Double.parseDouble(f.get("porcentaje_perdidas")),
                    Clasificacion.desdeReferencia(f.get("clasificacion_analitica"))));
        }
        return lista;
    }

    public static Informe comparar(List<Referencia> referencia, List<BalanceMensual> calculados, double toleranciaPct) {
        Map<String, BalanceMensual> porClave = new HashMap<>();
        Set<Integer> mesesCalculados = new HashSet<>();
        Set<String> transformadoresCalculados = new HashSet<>();
        for (BalanceMensual b : calculados) {
            porClave.put(b.mes() + "|" + b.transformerId(), b);
            mesesCalculados.add(b.mes());
            transformadoresCalculados.add(b.transformerId());
        }

        List<Comparacion> comparaciones = new ArrayList<>();
        int omitidas = 0;
        for (Referencia r : referencia) {
            if (!mesesCalculados.contains(r.mes()) || !transformadoresCalculados.contains(r.transformerId())) {
                omitidas++;
                continue;
            }
            BalanceMensual b = porClave.get(r.mes() + "|" + r.transformerId());
            if (b == null) {
                comparaciones.add(new Comparacion(r, null, 0, 0, 0, false, "sin calculo para ese mes"));
                continue;
            }
            double difIny = relativa(b.energiaInyectadaKwh(), r.inyectada());
            double difReg = relativa(b.energiaRegistradaKwh(), r.registrada());
            double difPct = b.porcentajePerdidas() - r.porcentaje();
            List<String> motivos = new ArrayList<>();
            if (Math.abs(difIny) > toleranciaPct) {
                motivos.add("inyectada fuera de tolerancia");
            }
            if (Math.abs(difReg) > toleranciaPct) {
                motivos.add("registrada fuera de tolerancia");
            }
            if (b.clasificacion() != r.clasificacion()) {
                motivos.add("clasificacion " + b.clasificacion() + " vs " + r.clasificacion());
            }
            comparaciones.add(new Comparacion(r, b, difIny, difReg, difPct, motivos.isEmpty(),
                    String.join("; ", motivos)));
        }
        return new Informe(comparaciones, omitidas, toleranciaPct);
    }

    private static double relativa(double calculado, double referencia) {
        return referencia == 0 ? 0 : (calculado - referencia) / referencia * 100.0;
    }
}
