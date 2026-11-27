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
                case "columnar" -> co.edu.icesi.ami.distribuida.analitica.NodoAnalitica.columnar(configuracion(a), a);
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
                Arquitectura distribuida Smart Grid AMI
                Uso: java -jar arquitectura-distribuida-all.jar <comando> [--config config/arquitectura.yaml] [opciones]

                Nodos:
                  almacenamiento   Nodo 3: RepositorioAMI y RepositorioConfig
                  ingesta          Nodo 2: cola, IngestWorker y ProcesadorEventos (requiere IceStorm)
                  trabajador       IngestWorker adicionales contra el nodo 2
                  analitica        Nodo 4: balance Fork/Join
                  aplicacion       Nodo 5: API Gateway

                Clientes:
                  dashboard        [--usuario U --clave C --puerto P]
                  terminal         --medidor M [--evento TAMPER|LAST_GASP|...] [--obs T] [--reintentos N] | --reenviar
                  cliente          [--anio A] [--mes M] [--todos] [--repetir N] [--ejecutar-balance] [--usuario U --clave C]

                Datos y analitica:
                  importar         --origen CARPETA [--telemetria ARCHIVO] [--solo-topologia] [--reemplazar]
                  columnar         [--anio A]  (copia columnar en el nodo 4; repetir tras cada importacion)
                  balance          [--anio A] [--estrategia umbral|umbral_y_alarma]
                  validar          --referencia balance_mensual_referencia.csv [--anio A] [--tolerancia PCT]
                """);
    }
}
