package co.edu.icesi.ami.distribuida.dominio;

/** Circuito de media tension. La zona es la que vigila un operador del COD. */
public record Circuito(String circuitId, String nombre, String subestacionId, String zona, double tensionKv) {
}
