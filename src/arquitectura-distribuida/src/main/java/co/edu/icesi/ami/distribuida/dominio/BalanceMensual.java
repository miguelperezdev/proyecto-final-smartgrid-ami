package co.edu.icesi.ami.distribuida.dominio;

/**
 * Balance de un transformador en un mes.
 * Perdida = E_macromedidor - suma de E_medidores; % = perdida / E_macromedidor * 100.
 */
public record BalanceMensual(
        int anio,
        int mes,
        String transformerId,
        String circuitId,
        double energiaInyectadaKwh,
        double energiaRegistradaKwh,
        int alarmasTamper,
        Clasificacion clasificacion) {

    public double perdidasKwh() {
        return energiaInyectadaKwh - energiaRegistradaKwh;
    }

    public double porcentajePerdidas() {
        return energiaInyectadaKwh == 0 ? 0 : perdidasKwh() / energiaInyectadaKwh * 100.0;
    }
}
