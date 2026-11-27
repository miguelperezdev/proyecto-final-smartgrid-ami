package co.edu.icesi.ami.distribuida.dominio;

/**
 * Balance agregado de un circuito en un mes.
 * El circuito es critico si su porcentaje agregado supera el umbral o si tiene al menos un transformador critico.
 */
public record BalanceCircuito(
        int anio,
        int mes,
        String circuitId,
        double energiaInyectadaKwh,
        double energiaRegistradaKwh,
        int transformadores,
        int transformadoresCriticos,
        Clasificacion clasificacion) {

    public double perdidasKwh() {
        return energiaInyectadaKwh - energiaRegistradaKwh;
    }

    public double porcentajePerdidas() {
        return energiaInyectadaKwh == 0 ? 0 : perdidasKwh() / energiaInyectadaKwh * 100.0;
    }
}
