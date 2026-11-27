package co.edu.icesi.ami.distribuida.util;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;

/** Registro minimo a consola con hora. Evita depender de un framework de logging. */
public final class Log {

    private static final DateTimeFormatter HORA = DateTimeFormatter.ofPattern("HH:mm:ss");

    private Log() {
    }

    public static void info(String formato, Object... args) {
        System.out.println("[" + LocalTime.now().format(HORA) + "] " + String.format(formato, args));
    }

    public static void error(String formato, Object... args) {
        System.err.println("[" + LocalTime.now().format(HORA) + "] ERROR " + String.format(formato, args));
    }
}
