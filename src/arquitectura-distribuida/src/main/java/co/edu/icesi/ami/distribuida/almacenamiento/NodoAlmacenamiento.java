package co.edu.icesi.ami.distribuida.almacenamiento;

import co.edu.icesi.ami.distribuida.config.Configuracion;
import co.edu.icesi.ami.distribuida.persistencia.BaseDatos;
import co.edu.icesi.ami.distribuida.persistencia.RepositorioParticiones;
import co.edu.icesi.ami.distribuida.persistencia.RepositorioTopologia;
import co.edu.icesi.ami.distribuida.persistencia.RepositorioUsuarios;
import co.edu.icesi.ami.distribuida.topologia.CatalogoTopologia;
import co.edu.icesi.ami.distribuida.util.ArranqueIce;
import co.edu.icesi.ami.distribuida.util.Log;
import com.zeroc.Ice.Communicator;
import com.zeroc.Ice.ObjectAdapter;
import com.zeroc.Ice.Util;
import java.sql.Connection;

/**
 * Nodo 3. Nodo de almacenamiento: JVM con Ice que expone RepositorioConfig (IConfigStore) y RepositorioAMI
 * (ITimeSeriesStore) en el puerto 10200 y guarda en PostgreSQL (ami_cod y ami_series).
 */
public final class NodoAlmacenamiento {

    private NodoAlmacenamiento() {
    }

    public static BaseDatos baseConfig(Configuracion cfg) {
        return new BaseDatos(cfg.texto("almacenamiento.config.url", "jdbc:postgresql://localhost:5432/ami_cod"),
                cfg.texto("almacenamiento.config.usuario", "ami"), cfg.texto("almacenamiento.config.clave", "ami"),
                cfg.zonaHoraria().getId(), "/sql/esquema-config.sql");
    }

    public static BaseDatos baseSeries(Configuracion cfg) {
        return new BaseDatos(cfg.texto("almacenamiento.series.url", "jdbc:postgresql://localhost:5432/ami_series"),
                cfg.texto("almacenamiento.series.usuario", "ami"), cfg.texto("almacenamiento.series.clave", "ami"),
                cfg.zonaHoraria().getId(), "/sql/esquema-series.sql");
    }

    public static int ejecutar(Configuracion cfg) throws Exception {
        try (Communicator com = ArranqueIce.crear(cfg, "almacenamiento")) {
            Runnable listo = ArranqueIce.instalarGancho(com, "almacenamiento");
            try {
                ejecutarNodo(cfg, com);
            } finally {
                listo.run();
            }
        }
        return 0;
    }

    private static void ejecutarNodo(Configuracion cfg, Communicator com) throws Exception {
        try (BaseDatos bdConfig = baseConfig(cfg); BaseDatos bdSeries = baseSeries(cfg)) {
            bdConfig.crearEsquema();
            bdSeries.crearEsquema();
            CatalogoTopologia catalogo;
            try (Connection c = bdConfig.nuevaConexion()) {
                catalogo = new RepositorioTopologia().cargar(c);
            }
            if (catalogo.estaVacio()) {
                throw new IllegalStateException("La topologia esta vacia. Ejecute primero: "
                        + "importar --origen <carpeta de muestra> --solo-topologia");
            }
            try (Connection c = bdConfig.nuevaConexion()) {
                Log.info("RepositorioConfig: %d cuentas de usuario",
                        new RepositorioUsuarios().sincronizar(c, cfg.objetos("almacenamiento.usuarios")));
            }
            RepositorioParticiones particiones = new RepositorioParticiones(cfg.zonaHoraria());
            try (Connection c = bdSeries.nuevaConexion()) {
                for (String anio : cfg.lista("importacion.anios")) {
                    particiones.asegurarAnio(c, Integer.parseInt(anio));
                }
            }
            Log.info("Almacenamiento: %d circuitos, %d transformadores, %d medidores | series %s",
                    catalogo.circuitos().size(), catalogo.transformadores().size(), catalogo.cantidadMedidores(),
                    bdSeries.url());

            String endpoints = cfg.texto("almacenamiento.endpoints", "tcp -h 0.0.0.0 -p 10200");
            ObjectAdapter adaptador = com.createObjectAdapterWithEndpoints("Almacenamiento", endpoints);
            adaptador.add(new RepositorioAMI(bdSeries, catalogo, "distribuida"),
                    Util.stringToIdentity("ITimeSeriesStore"));
            adaptador.add(new RepositorioConfig(bdConfig, catalogo, java.util.List.copyOf(catalogo.medidores())),
                    Util.stringToIdentity("IConfigStore"));
            // IDataReader: lo consumen los LectorDataSet de los Workers (nodo 6).
            try (DataReaderAMI lectorHistorico = new DataReaderAMI(bdSeries, particiones,
                    cfg.entero("almacenamiento.lectura_historico.fetch_size", 10000),
                    cfg.entero("almacenamiento.lectura_historico.postgres_paralelo", 0),
                    cfg.entero("almacenamiento.lectura_historico.cursor_inactivo_s", 60))) {
                adaptador.add(lectorHistorico, Util.stringToIdentity("IDataReader"));
                adaptador.activate();
                Log.info("Nodo 3 listo: ITimeSeriesStore, IConfigStore e IDataReader en %s", endpoints);
                com.waitForShutdown();
            }
        }
    }
}
