package co.edu.icesi.ami.distribuida.analitica;

import co.edu.icesi.ami.distribuida.dominio.Clasificacion;

/** Critico si el porcentaje de perdidas supera el umbral (8 % por defecto). */
public record ClasificacionPorUmbral(double umbralPct) implements EstrategiaClasificacion {

    @Override
    public Clasificacion clasificar(double porcentajePerdidas, int alarmasTamper) {
        return porcentajePerdidas > umbralPct ? Clasificacion.CRITICO : Clasificacion.NORMAL;
    }

    @Override
    public String nombre() {
        return "umbral";
    }
}
