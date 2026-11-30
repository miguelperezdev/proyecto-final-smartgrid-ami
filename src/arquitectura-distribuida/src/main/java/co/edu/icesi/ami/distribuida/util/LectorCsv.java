package co.edu.icesi.ami.distribuida.util;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Lector de los CSV pequenos del dataset (topologia y balance de referencia).
 * Soporta campos entre comillas. La telemetria no pasa por aqui: se lee con DuckDB.
 */
public final class LectorCsv {

    private LectorCsv() {
    }

    /** Devuelve cada fila como mapa columna -> valor, usando la cabecera. */
    public static List<Map<String, String>> leer(Path archivo) throws IOException {
        List<Map<String, String>> filas = new ArrayList<>();
        try (BufferedReader lector = Files.newBufferedReader(archivo, StandardCharsets.UTF_8)) {
            String cabecera = lector.readLine();
            if (cabecera == null) {
                return filas;
            }
            if (cabecera.startsWith("﻿")) {
                cabecera = cabecera.substring(1);
            }
            List<String> columnas = separar(cabecera);
            String linea;
            int numero = 1;
            while ((linea = lector.readLine()) != null) {
                numero++;
                if (linea.isBlank()) {
                    continue;
                }
                List<String> valores = separar(linea);
                if (valores.size() != columnas.size()) {
                    throw new IOException(archivo + " linea " + numero + ": se esperaban "
                            + columnas.size() + " columnas y hay " + valores.size());
                }
                Map<String, String> fila = new HashMap<>();
                for (int i = 0; i < columnas.size(); i++) {
                    fila.put(columnas.get(i).trim(), valores.get(i).trim());
                }
                filas.add(fila);
            }
        }
        return filas;
    }

    static List<String> separar(String linea) {
        List<String> campos = new ArrayList<>();
        StringBuilder actual = new StringBuilder();
        boolean enComillas = false;
        for (int i = 0; i < linea.length(); i++) {
            char c = linea.charAt(i);
            if (enComillas) {
                if (c == '"' && i + 1 < linea.length() && linea.charAt(i + 1) == '"') {
                    actual.append('"');
                    i++;
                } else if (c == '"') {
                    enComillas = false;
                } else {
                    actual.append(c);
                }
            } else if (c == '"') {
                enComillas = true;
            } else if (c == ',') {
                campos.add(actual.toString());
                actual.setLength(0);
            } else {
                actual.append(c);
            }
        }
        campos.add(actual.toString());
        return campos;
    }
}
