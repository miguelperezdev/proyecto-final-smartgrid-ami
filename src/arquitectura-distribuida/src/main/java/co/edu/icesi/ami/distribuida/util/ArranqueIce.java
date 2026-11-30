package co.edu.icesi.ami.distribuida.util;

import co.edu.icesi.ami.distribuida.config.Configuracion;
import com.zeroc.Ice.Communicator;
import com.zeroc.Ice.InitializationData;
import com.zeroc.Ice.Util;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Creacion del comunicador Ice a partir de la configuracion y cierre ordenado con SIGTERM. */
public final class ArranqueIce {

    private ArranqueIce() {
    }

    /** Propiedades globales {@code ice} mas las de la seccion del nodo ({@code <seccion>.ice}). Sin SSL. */
    public static Communicator crear(Configuracion cfg, String seccion) {
        return crear(cfg, seccion, false, false);
    }

    /**
     * Igual que {@link #crear(Configuracion, String)} y, si ssl.habilitado, carga el plugin IceSSL.
     * Un servidor (servidor=true) presenta su certificado (keystore); un cliente solo verifica el del servidor
     * con el truststore. Los certificados se generan con scripts/generar-certificados.sh.
     */
    public static Communicator crear(Configuracion cfg, String seccion, boolean usaSsl, boolean servidor) {
        InitializationData init = new InitializationData();
        init.properties = Util.createProperties();
        cfg.propiedadesIce(seccion).forEach(init.properties::setProperty);
        // El contrato usa java:package. Sin esta propiedad Ice no encuentra las clases de las excepciones que
        // llegan por la red y el cliente recibe UnknownUserException en vez de AccesoDenegado u OperacionInvalida.
        init.properties.setProperty("Ice.Package.contrato", "co.edu.icesi.ami");
        if (usaSsl && cfg.booleano("ssl.habilitado", true)) {
            String clave = cfg.texto("ssl.clave", "ami-clave-ssl");
            init.properties.setProperty("Ice.Plugin.IceSSL", "com.zeroc.IceSSL.PluginFactory");
            init.properties.setProperty("IceSSL.Truststore", cfg.texto("ssl.truststore", "certificados/confianza.p12"));
            init.properties.setProperty("IceSSL.TruststorePassword", clave);
            init.properties.setProperty("IceSSL.TruststoreType", "PKCS12");
            init.properties.setProperty("IceSSL.CheckCertName", "0");
            if (servidor) {
                init.properties.setProperty("IceSSL.Keystore", cfg.texto("ssl.keystore", "certificados/servidor.p12"));
                init.properties.setProperty("IceSSL.KeystorePassword", clave);
                init.properties.setProperty("IceSSL.Password", clave);
                init.properties.setProperty("IceSSL.KeystoreType", "PKCS12");
                // Los clientes no presentan certificado: se identifican con usuario y clave de sesion.
                init.properties.setProperty("IceSSL.VerifyPeer", "0");
            } else {
                init.properties.setProperty("IceSSL.VerifyPeer", "1");
            }
        }
        return Util.initialize(init);
    }

    /** Sin SSL (ssl.habilitado=false, solo desarrollo) los endpoints "ssl" pasan a "tcp". */
    public static String endpoint(Configuracion cfg, String endpoint) {
        if (cfg.booleano("ssl.habilitado", true)) {
            return endpoint;
        }
        return endpoint.replaceAll("(^|:)\\s*ssl\\b", "$1tcp");
    }

    /**
     * Instala el gancho de SIGTERM (scripts/detener.sh): detiene Ice para que {@code waitForShutdown} retorne y
     * espera a que el nodo termine de cerrar sus recursos (diario de la cola, metricas, base de datos).
     * Devuelve la accion que el nodo debe ejecutar como ultimo paso, cuando ya cerro todo.
     */
    public static Runnable instalarGancho(Communicator com, String nombre) {
        CountDownLatch cerrado = new CountDownLatch(1);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            Log.info("Deteniendo %s...", nombre);
            com.shutdown();
            try {
                cerrado.await(20, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, "apagado-" + nombre));
        return cerrado::countDown;
    }
}
