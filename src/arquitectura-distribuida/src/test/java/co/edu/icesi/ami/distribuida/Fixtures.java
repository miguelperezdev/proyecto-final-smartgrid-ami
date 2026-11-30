package co.edu.icesi.ami.distribuida;

import co.edu.icesi.ami.distribuida.dominio.Circuito;
import co.edu.icesi.ami.distribuida.dominio.Medidor;
import co.edu.icesi.ami.distribuida.dominio.Transformador;
import co.edu.icesi.ami.distribuida.topologia.CatalogoTopologia;
import java.util.List;

/** Topologia minima: un circuito, dos transformadores, cada uno con macromedidor y dos clientes. */
public final class Fixtures {

    private Fixtures() {
    }

    public static CatalogoTopologia catalogo() {
        Circuito c = new Circuito("MT-01", "Circuito MT-01", "SUB-01", "Comuna 2", 13.2);
        Transformador t1 = new Transformador("T-101", "MT-01", "MACRO-T-101", 75, 3.4, -76.5, "S01");
        Transformador t2 = new Transformador("T-102", "MT-01", "MACRO-T-102", 75, 3.4, -76.5, "S02");
        return new CatalogoTopologia(List.of(c), List.of(t1, t2), List.of(
                new Medidor("MACRO-T-101", "T-101", Medidor.TIPO_MACRO, null, 0, 0, true),
                new Medidor("SM-0001", "T-101", "Residencial", 2, 0, 0, false),
                new Medidor("SM-0002", "T-101", "Residencial", 3, 0, 0, false),
                new Medidor("MACRO-T-102", "T-102", Medidor.TIPO_MACRO, null, 0, 0, true),
                new Medidor("SM-0003", "T-102", "Comercial", null, 0, 0, false),
                new Medidor("SM-0004", "T-102", "Residencial", 4, 0, 0, false)));
    }
}
