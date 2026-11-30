package co.edu.icesi.ami.monolito.estado;

import co.edu.icesi.ami.monolito.dominio.Circuito;
import co.edu.icesi.ami.monolito.dominio.EstadoTransformador;
import co.edu.icesi.ami.monolito.dominio.Transformador;
import co.edu.icesi.ami.monolito.topologia.CatalogoTopologia;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Estado de la red en memoria, por transformador.
 *
 * Quien modifica el estado toma el candado del transformador, calcula el estado nuevo, lo guarda en la base de
 * datos dentro de su transaccion y solo despues del COMMIT lo publica aqui. Asi la memoria nunca queda adelante
 * de la base de datos. La consola lee estas fotografias inmutables sin bloquear.
 */
public final class EstadoRed {

    private final CatalogoTopologia catalogo;
    private final Map<String, EstadoTransformador> estados = new ConcurrentHashMap<>();
    private final Map<String, Object> candados = new ConcurrentHashMap<>();

    public EstadoRed(CatalogoTopologia catalogo, Collection<EstadoTransformador> guardados) {
        this.catalogo = catalogo;
        for (Transformador t : catalogo.transformadores()) {
            estados.put(t.transformerId(), EstadoTransformador.inicial(t.transformerId(), t.circuitId()));
            candados.put(t.transformerId(), new Object());
        }
        for (EstadoTransformador e : guardados) {
            if (estados.containsKey(e.transformerId())) {
                estados.put(e.transformerId(), e);
            }
        }
    }

    public Object candado(String transformerId) {
        Object c = candados.get(transformerId);
        if (c == null) {
            throw new IllegalArgumentException("Transformador desconocido: " + transformerId);
        }
        return c;
    }

    public EstadoTransformador actual(String transformerId) {
        return estados.get(transformerId);
    }

    /** Publica un estado ya confirmado en la base de datos. Llamar con el candado tomado. */
    public void publicar(EstadoTransformador e) {
        estados.put(e.transformerId(), e);
    }

    public List<EstadoTransformador> deZona(String zona) {
        List<EstadoTransformador> lista = new ArrayList<>();
        for (Circuito c : catalogo.circuitosDeZona(zona)) {
            for (Transformador t : catalogo.transformadoresDe(c.circuitId())) {
                lista.add(estados.get(t.transformerId()));
            }
        }
        return lista;
    }
}
