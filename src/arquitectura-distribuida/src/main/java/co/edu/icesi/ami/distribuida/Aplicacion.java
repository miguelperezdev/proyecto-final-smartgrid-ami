package co.edu.icesi.ami.distribuida;

import co.edu.icesi.ami.distribuida.config.Argumentos;
import co.edu.icesi.ami.distribuida.config.Configuracion;
import co.edu.icesi.ami.distribuida.util.Log;
import java.nio.file.Path;
import java.util.Locale;

/** Punto de entrada: un comando por nodo y por cliente del Deployment. */
public final class Aplicacion {

    private Aplicacion() {
    }

    public static void main(String[] args) {
        Locale.setDefault(Locale.ROOT);
        int codigo;
        try {
            Argumentos a = Argumentos.interpretar(args);
            codigo = switch (a.comando()) {
                case "almacenamiento" -> co.edu.icesi.ami.distribuida.almacenamiento.NodoAlmacenamiento
                        .ejecutar(configuracion(a));
                case "ingesta" -> co.edu.icesi.ami.distribuida.ingesta.NodoIngesta.ejecutar(configuracion(a));
                case "trabajador" -> co.edu.icesi.ami.distribuida.ingesta.NodoIngesta
                        .ejecutarTrabajador(configuracion(a));
                case "aplicacion" -> co.edu.icesi.ami.distribuida.aplicacion.NodoAplicacion
                        .ejecutar(configuracion(a));
                case "dashboard" -> co.edu.icesi.ami.distribuida.clientes.DashboardCOD.ejecutar(configuracion(a), a);
                case "terminal" -> co.edu.icesi.ami.distribuida.clientes.TerminalCampo.ejecutar(configuracion(a), a);
                case "cliente" -> co.edu.icesi.ami.distribuida.clientes.ClienteApiExterno.ejecutar(configuracion(a), a);
                case "analitica" -> co.edu.icesi.ami.distribuida.analitica.NodoAnalitica.servir(configuracion(a));
                case "worker" -> co.edu.icesi.ami.distribuida.worker.NodoWorker.servir(configuracion(a), a);
                case "columnar" -> co.edu.icesi.ami.distribuida.worker.NodoWorker.columnar(configuracion(a), a);
                case "balance" -> co.edu.icesi.ami.distribuida.analitica.NodoAnalitica.balance(configuracion(a), a);
                case "validar" -> co.edu.icesi.ami.distribuida.analitica.NodoAnalitica.validar(configuracion(a), a);
                case "importar" -> co.edu.icesi.ami.distribuida.analitica.NodoAnalitica.importar(configuracion(a), a);
                default -> {
                    ayuda();
                    yield a.comando().equals("ayuda") ? 0 : 2;
                }
            };
        } catch (IllegalArgumentException | IllegalStateException e) {
            Log.error("%s", e.getMessage());
            codigo = 2;
        } catch (Exception e) {
            Log.error("%s", e);
            e.printStackTrace();
            codigo = 1;
        }
        System.exit(codigo);
    }

    static Configuracion configuracion(Argumentos a) throws java.io.IOException {
        Path ruta = Path.of(a.opcion("config", "config/arquitectura.yaml"));
        Log.info("Configuracion %s", ruta);
        return Configuracion.cargar(ruta);
    }

    private static void ayuda() {
        System.out.println("""
                Arquitectura distribuida Smart Grid AMI (6 nodos)
                Uso: java -jar arquitectura-distribuida-all.jar <comando> [--config config/arquitectura.yaml] [opciones]

                Nodos:
                  almacenamiento   Nodo 3: RepositorioAMI y RepositorioConfig
                  ingesta          Nodo 2: cola, IngestWorker y ProcesadorEventos (requiere IceStorm)
                  trabajador       IngestWorker adicionales contra el nodo 2
                  analitica        Nodo 4: Master analitico (MotorPerdidas, reparte el balance entre los Workers)
                  aplicacion       Nodo 5: API Gateway
                  worker           Nodo 6: Worker analitico {1..N} [--puerto P] [--nombre N]

                Clientes:
                  dashboard        [--usuario U --clave C --puerto P]
                  terminal         --medidor M [--evento TAMPER|LAST_GASP|...] [--obs T] [--reintentos N] | --reenviar
                  cliente          [--anio A] [--mes M] [--todos] [--repetir N] [--ejecutar-balance] [--usuario U --clave C]

                Datos y analitica:
                  importar         --origen CARPETA [--telemetria ARCHIVO] [--solo-topologia] [--reemplazar]
                  columnar         [--anio A]  (copia columnar local del Worker; repetir tras cada importacion)
                  balance          [--anio A]  (pide la corrida al Master y espera; la estrategia es analitica.estrategia)
                  validar          --referencia balance_mensual_referencia.csv [--anio A] [--tolerancia PCT]
                """);
    }
}
