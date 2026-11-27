package co.edu.icesi.ami.distribuida.topologia;

import co.edu.icesi.ami.distribuida.dominio.Circuito;
import co.edu.icesi.ami.distribuida.dominio.Medidor;
import co.edu.icesi.ami.distribuida.dominio.Transformador;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * Topologia de la red en memoria: circuito -> transformador -> medidor.
 * Se carga una vez al iniciar; es de solo lectura, asi que se puede consultar desde cualquier hilo.
 */
public final class CatalogoTopologia {

    private final Map<String, Circuito> circuitos = new TreeMap<>();
    private final Map<String, Transformador> transformadores = new TreeMap<>();
    private final Map<String, Medidor> medidores = new HashMap<>();
    private final Map<String, List<Medidor>> clientesPorTransformador = new HashMap<>();
    private final Map<String, List<Transformador>> transformadoresPorCircuito = new HashMap<>();
    private final Map<String, List<Circuito>> circuitosPorZona = new LinkedHashMap<>();

    public CatalogoTopologia(Collection<Circuito> cs, Collection<Transformador> ts, Collection<Medidor> ms) {
        cs.forEach(c -> circuitos.put(c.circuitId(), c));
        ts.forEach(t -> transformadores.put(t.transformerId(), t));
        ms.forEach(m -> medidores.put(m.meterId(), m));

        for (Transformador t : transformadores.values()) {
            if (!circuitos.containsKey(t.circuitId())) {
                throw new IllegalStateException("Transformador " + t.transformerId()
                        + " apunta a un circuito inexistente: " + t.circuitId());
            }
            transformadoresPorCircuito.computeIfAbsent(t.circuitId(), k -> new ArrayList<>()).add(t);
        }
        for (Medidor m : medidores.values()) {
            if (!transformadores.containsKey(m.transformerId())) {
                throw new IllegalStateException("Medidor " + m.meterId()
                        + " apunta a un transformador inexistente: " + m.transformerId());
            }
            if (!m.esMacromedidor()) {
                clientesPorTransformador.computeIfAbsent(m.transformerId(), k -> new ArrayList<>()).add(m);
            }
        }
        for (Circuito c : circuitos.values()) {
            circuitosPorZona.computeIfAbsent(c.zona(), k -> new ArrayList<>()).add(c);
        }
    }

    public Optional<Medidor> medidor(String meterId) {
        return Optional.ofNullable(medidores.get(meterId));
    }

    public Optional<Transformador> transformador(String transformerId) {
        return Optional.ofNullable(transformadores.get(transformerId));
    }

    public Optional<Circuito> circuito(String circuitId) {
        return Optional.ofNullable(circuitos.get(circuitId));
    }

    public Collection<Circuito> circuitos() {
        return Collections.unmodifiableCollection(circuitos.values());
    }

    public Collection<Transformador> transformadores() {
        return Collections.unmodifiableCollection(transformadores.values());
    }

    public Collection<Medidor> medidores() {
        return Collections.unmodifiableCollection(medidores.values());
    }

    public int cantidadMedidores() {
        return medidores.size();
    }

    public List<Medidor> clientesDe(String transformerId) {
        return clientesPorTransformador.getOrDefault(transformerId, List.of());
    }

    public List<Transformador> transformadoresDe(String circuitId) {
        return transformadoresPorCircuito.getOrDefault(circuitId, List.of());
    }

    public List<String> zonas() {
        return List.copyOf(circuitosPorZona.keySet());
    }

    public List<Circuito> circuitosDeZona(String zona) {
        return circuitosPorZona.getOrDefault(zona, List.of());
    }

    public String circuitoDe(String transformerId) {
        Transformador t = transformadores.get(transformerId);
        return t == null ? null : t.circuitId();
    }

    public boolean estaVacio() {
        return transformadores.isEmpty();
    }
}
