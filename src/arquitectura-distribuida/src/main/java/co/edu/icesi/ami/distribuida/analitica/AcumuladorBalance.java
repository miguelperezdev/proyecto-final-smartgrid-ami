package co.edu.icesi.ami.distribuida.analitica;

import co.edu.icesi.ami.contrato.RangoMedidor;
import co.edu.icesi.ami.distribuida.dominio.BalanceCircuito;
import co.edu.icesi.ami.distribuida.dominio.BalanceMensual;
import co.edu.icesi.ami.distribuida.dominio.Clasificacion;
import co.edu.icesi.ami.distribuida.dominio.CodigoEvento;
import co.edu.icesi.ami.distribuida.dominio.Medidor;
import co.edu.icesi.ami.distribuida.dominio.Transformador;
import co.edu.icesi.ami.distribuida.topologia.CatalogoTopologia;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Acumula lecturas y calcula el balance. No sabe de dónde vienen las filas, asi que se prueba sin base de datos.
 *
 * La energia de un medidor en un mes es MAX - MIN de su energia acumulada, nunca la suma de lecturas.
 * Memoria: una entrada por (medidor, mes); 720 medidores x 12 meses = 8.640 entradas como maximo.
 */
public final class AcumuladorBalance {

    /** Minimo y maximo de energia acumulada de un medidor en un periodo. */
    private static final class Rango {
        double min = Double.POSITIVE_INFINITY;
        double max = Double.NEGATIVE_INFINITY;

        void registrar(double v) {
            if (v < min) {
                min = v;
            }
            if (v > max) {
                max = v;
            }
        }

        double energia() {
            return max - min;
        }
    }

    private final CatalogoTopologia catalogo;
    /** medidor -> periodo (anio * 100 + mes) -> rango. */
    private final Map<String, Map<Integer, Rango>> rangos = new HashMap<>();
    /** transformador -> periodo -> alarmas TAMPER. */
    private final Map<String, Map<Integer, Integer>> tamper = new HashMap<>();
    private long filas;
    private long filasMedidorDesconocido;

    public AcumuladorBalance(CatalogoTopologia catalogo) {
        this.catalogo = catalogo;
    }

    public void registrar(String meterId, int anio, int mes, double energiaKwh, CodigoEvento evento) {
        filas++;
        int periodo = anio * 100 + mes;
        rangos.computeIfAbsent(meterId, k -> new HashMap<>())
                .computeIfAbsent(periodo, k -> new Rango())
                .registrar(energiaKwh);
        if (evento == CodigoEvento.TAMPER) {
            catalogo.medidor(meterId).ifPresent(m ->
                    tamper.computeIfAbsent(m.transformerId(), k -> new HashMap<>()).merge(periodo, 1, Integer::sum));
        }
    }

    /** Incorpora el resultado que un Worker calculo para un medidor en un mes. */
    public void registrarRango(int anio, RangoMedidor r) {
        registrar(anio, r.meterId, r.mes, r.min, r.max, r.filas, r.alarmasTamper);
    }

    /** Incorpora el resultado de una tarea del Fork/Join local (una hoja por medidor y mes). */
    public void registrarRango(int anio, FuenteSegmentos.Rango r) {
        registrar(anio, r.meterId(), r.mes(), r.min(), r.max(), r.filas(), r.alarmasTamper());
    }

    private void registrar(int anio, String meterId, int mes, double min, double max, long filasRango,
                           int alarmasTamper) {
        filas += filasRango;
        int periodo = anio * 100 + mes;
        Rango rango = rangos.computeIfAbsent(meterId, k -> new HashMap<>())
                .computeIfAbsent(periodo, k -> new Rango());
        rango.registrar(min);
        rango.registrar(max);
        if (alarmasTamper > 0) {
            catalogo.medidor(meterId).ifPresent(m -> tamper
                    .computeIfAbsent(m.transformerId(), k -> new HashMap<>())
                    .merge(periodo, alarmasTamper, Integer::sum));
        }
    }

    public long filas() {
        return filas;
    }

    public long filasMedidorDesconocido() {
        return filasMedidorDesconocido;
    }

    /** Balance por transformador y mes. Omite los periodos sin datos del macromedidor. */
    public List<BalanceMensual> balancesPorTransformador(EstrategiaClasificacion estrategia) {
        filasMedidorDesconocido = rangos.keySet().stream().filter(m -> catalogo.medidor(m).isEmpty()).count();
        List<BalanceMensual> resultado = new ArrayList<>();
        for (Transformador t : catalogo.transformadores()) {
            Map<Integer, Rango> macro = rangos.getOrDefault(t.macromedidorId(), Map.of());
            for (int periodo : new TreeSet<>(macro.keySet())) {
                double inyectada = macro.get(periodo).energia();
                double registrada = 0;
                for (Medidor m : catalogo.clientesDe(t.transformerId())) {
                    Rango r = rangos.getOrDefault(m.meterId(), Map.of()).get(periodo);
                    if (r != null) {
                        registrada += r.energia();
                    }
                }
                int alarmas = tamper.getOrDefault(t.transformerId(), Map.of()).getOrDefault(periodo, 0);
                double pct = inyectada == 0 ? 0 : (inyectada - registrada) / inyectada * 100.0;
                resultado.add(new BalanceMensual(periodo / 100, periodo % 100, t.transformerId(), t.circuitId(),
                        inyectada, registrada, alarmas, estrategia.clasificar(pct, alarmas)));
            }
        }
        resultado.sort(Comparator.comparingInt(BalanceMensual::anio).thenComparingInt(BalanceMensual::mes)
                .thenComparing(BalanceMensual::transformerId));
        return resultado;
    }

    /**
     * Agrega por circuito y mes. Un circuito es critico si su porcentaje agregado supera el umbral
     * o si tiene al menos un transformador critico ese mes.
     */
    public static List<BalanceCircuito> agregarPorCircuito(List<BalanceMensual> balances, double umbralPct) {
        record Clave(int anio, int mes, String circuito) {
        }
        Map<Clave, double[]> acumulado = new TreeMap<>(Comparator.comparingInt(Clave::anio)
                .thenComparingInt(Clave::mes).thenComparing(Clave::circuito));
        for (BalanceMensual b : balances) {
            double[] a = acumulado.computeIfAbsent(new Clave(b.anio(), b.mes(), b.circuitId()), k -> new double[4]);
            a[0] += b.energiaInyectadaKwh();
            a[1] += b.energiaRegistradaKwh();
            a[2] += 1;
            a[3] += b.clasificacion() == Clasificacion.CRITICO ? 1 : 0;
        }
        List<BalanceCircuito> lista = new ArrayList<>();
        acumulado.forEach((k, a) -> {
            double pct = a[0] == 0 ? 0 : (a[0] - a[1]) / a[0] * 100.0;
            Clasificacion c = pct > umbralPct || a[3] > 0 ? Clasificacion.CRITICO : Clasificacion.NORMAL;
            lista.add(new BalanceCircuito(k.anio(), k.mes(), k.circuito(), a[0], a[1], (int) a[2], (int) a[3], c));
        });
        return lista;
    }
}
