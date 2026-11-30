package co.edu.icesi.ami.monolito.analitica;

import co.edu.icesi.ami.monolito.dominio.Clasificacion;

/** Critico si supera el umbral o si el transformador tuvo alarmas de manipulacion (TAMPER) ese mes. */
public record ClasificacionPorUmbralYAlarma(double umbralPct) implements EstrategiaClasificacion {

    @Override
    public Clasificacion clasificar(double porcentajePerdidas, int alarmasTamper) {
        return porcentajePerdidas > umbralPct || alarmasTamper > 0 ? Clasificacion.CRITICO : Clasificacion.NORMAL;
    }

    @Override
    public String nombre() {
        return "umbral_y_alarma";
    }
}
