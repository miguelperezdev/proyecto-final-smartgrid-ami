package co.edu.icesi.ami.distribuida.analitica;

import co.edu.icesi.ami.distribuida.dominio.Clasificacion;

/**
 * Strategy de clasificacion de perdidas.
 *
 * Permite cambiar el criterio sin tocar el calculador del balance. Existe porque hay una hipotesis abierta
 * (AGENTS.md, Parte I): la categoria ALTO RIESGO de la referencia podria depender de TAMPER_ALARM y no solo
 * del porcentaje.
 */
public interface EstrategiaClasificacion {

    Clasificacion clasificar(double porcentajePerdidas, int alarmasTamper);

    String nombre();

    double umbralPct();

    /** Fabrica a partir del nombre configurado en analitica.estrategia. */
    static EstrategiaClasificacion desde(String nombre, double umbralPct) {
        return switch (nombre.trim().toLowerCase()) {
            case "umbral" -> new ClasificacionPorUmbral(umbralPct);
            case "umbral_y_alarma" -> new ClasificacionPorUmbralYAlarma(umbralPct);
            default -> throw new IllegalArgumentException(
                    "Estrategia desconocida: " + nombre + " (use umbral o umbral_y_alarma)");
        };
    }
}
