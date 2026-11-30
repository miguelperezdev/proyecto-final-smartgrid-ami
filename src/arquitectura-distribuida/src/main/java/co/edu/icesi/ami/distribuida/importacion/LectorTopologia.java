package co.edu.icesi.ami.distribuida.importacion;

import co.edu.icesi.ami.distribuida.dominio.Circuito;
import co.edu.icesi.ami.distribuida.dominio.Medidor;
import co.edu.icesi.ami.distribuida.dominio.Transformador;
import co.edu.icesi.ami.distribuida.util.LectorCsv;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Lee circuitos.csv, transformadores.csv y medidores.csv de una carpeta de muestra.
 * Agrega un Medidor por cada macromedidor de transformadores.csv, porque medidores.csv solo trae clientes.
 */
public final class LectorTopologia {

    public record Topologia(List<Circuito> circuitos, List<Transformador> transformadores, List<Medidor> medidores) {
    }

    private LectorTopologia() {
    }

    public static Topologia leer(Path carpeta) throws IOException {
        List<Circuito> circuitos = new ArrayList<>();
        for (Map<String, String> f : LectorCsv.leer(requerido(carpeta, "circuitos.csv"))) {
            circuitos.add(new Circuito(f.get("circuit_id"), f.get("nombre"), f.get("subestacion_id"), f.get("zona"),
                    decimal(f.get("tension_nominal_kv"))));
        }

        List<Transformador> transformadores = new ArrayList<>();
        List<Medidor> medidores = new ArrayList<>();
        for (Map<String, String> f : LectorCsv.leer(requerido(carpeta, "transformadores.csv"))) {
            Transformador t = new Transformador(f.get("transformer_id"), f.get("circuit_id"), f.get("macromedidor_id"),
                    decimal(f.get("capacidad_kva")), decimal(f.get("latitud")), decimal(f.get("longitud")),
                    f.get("barrio"));
            transformadores.add(t);
            medidores.add(new Medidor(t.macromedidorId(), t.transformerId(), Medidor.TIPO_MACRO, null,
                    t.latitud(), t.longitud(), true));
        }

        for (Map<String, String> f : LectorCsv.leer(requerido(carpeta, "medidores.csv"))) {
            String estrato = f.get("estrato");
            medidores.add(new Medidor(f.get("meter_id"), f.get("transformer_id"), f.get("tipo_usuario"),
                    estrato == null || estrato.isBlank() ? null : (int) Double.parseDouble(estrato),
                    decimal(f.get("latitud")), decimal(f.get("longitud")),
                    Medidor.esIdentificadorMacro(f.get("meter_id"))));
        }
        return new Topologia(circuitos, transformadores, medidores);
    }

    private static Path requerido(Path carpeta, String nombre) throws IOException {
        Path p = carpeta.resolve(nombre);
        if (!Files.isRegularFile(p)) {
            throw new IOException("No existe " + p);
        }
        return p;
    }

    private static double decimal(String s) {
        return s == null || s.isBlank() ? 0 : Double.parseDouble(s);
    }
}
