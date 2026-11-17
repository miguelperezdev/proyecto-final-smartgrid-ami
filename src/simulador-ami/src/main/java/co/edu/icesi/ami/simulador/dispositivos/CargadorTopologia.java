package co.edu.icesi.ami.simulador.dispositivos;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * Crea los dispositivos a partir de medidores.csv y transformadores.csv de la muestra,
 * para que todo meter_id enviado exista en la implementacion destino.
 */
public final class CargadorTopologia {

    private CargadorTopologia() {
    }

    public static List<DispositivoSimulado> cargar(Path carpeta, int maxTransformadores, boolean incluirMacros,
            int intervaloLecturaS, Random azar) throws IOException {
        List<String[]> transformadores = leer(carpeta.resolve("transformadores.csv"));
        List<String[]> medidores = leer(carpeta.resolve("medidores.csv"));
        int iT = indice(transformadores.get(0), "transformer_id");
        int iMacro = indice(transformadores.get(0), "macromedidor_id");
        int iM = indice(medidores.get(0), "meter_id");
        int iMT = indice(medidores.get(0), "transformer_id");

        Set<String> elegidos = new LinkedHashSet<>();
        List<DispositivoSimulado> lista = new ArrayList<>();
        for (String[] t : transformadores.subList(1, transformadores.size())) {
            if (maxTransformadores > 0 && elegidos.size() >= maxTransformadores) {
                break;
            }
            elegidos.add(t[iT]);
            if (incluirMacros) {
                lista.add(new DispositivoSimulado(t[iMacro], t[iT], true, intervaloLecturaS, azar));
            }
        }
        for (String[] m : medidores.subList(1, medidores.size())) {
            if (elegidos.contains(m[iMT])) {
                lista.add(new DispositivoSimulado(m[iM], m[iMT], false, intervaloLecturaS, azar));
            }
        }
        if (lista.isEmpty()) {
            throw new IllegalStateException("No hay dispositivos para simular en " + carpeta);
        }
        return lista;
    }

    private static List<String[]> leer(Path archivo) throws IOException {
        List<String[]> filas = new ArrayList<>();
        try (BufferedReader r = Files.newBufferedReader(archivo, StandardCharsets.UTF_8)) {
            String linea;
            while ((linea = r.readLine()) != null) {
                if (!linea.isBlank()) {
                    // medidores.csv y transformadores.csv no tienen campos entre comillas.
                    filas.add(Arrays.stream(linea.split(",", -1)).map(String::trim).toArray(String[]::new));
                }
            }
        }
        if (filas.isEmpty()) {
            throw new IOException("Archivo vacio: " + archivo);
        }
        return filas;
    }

    private static int indice(String[] cabecera, String columna) throws IOException {
        for (int i = 0; i < cabecera.length; i++) {
            if (cabecera[i].replace("﻿", "").equals(columna)) {
                return i;
            }
        }
        throw new IOException("Falta la columna " + columna);
    }
}
