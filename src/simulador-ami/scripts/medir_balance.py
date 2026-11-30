#!/usr/bin/env python3
"""Mide tiempo y recursos del balance anual, igual para el monolito y la distribuida (solo Linux, sin dependencias).

Cuenta unicamente los procesos propios: el comando que lanza el balance (y sus hijos), los nodos cuyos PID se
indiquen y todo el cluster de PostgreSQL. En una maquina compartida, vmstat mezcla la carga ajena.

  CPU     segundos de CPU (usuario + sistema) consumidos durante la corrida por esos procesos.
  Memoria pico de la suma de PSS (/proc/<pid>/smaps_rollup): la memoria compartida se reparte entre quienes la
          usan, asi los buffers de PostgreSQL no se cuentan una vez por conexion. No incluye la cache de paginas
          del sistema que no este mapeada por un proceso.
  Disco   bytes leidos del dispositivo en toda la maquina (/proc/diskstats): sirve para saber si la corrida
          leyo de disco o de cache; incluye lo que lean otros.

Uso:
  medir_balance.py --etiqueta monolito --salida balance-recursos.csv --repeticiones 3 \\
      --postgres ~/ami_miguel/pgdata [--pids ~/ami_miguel/run/analitica.pid ...] -- COMANDO [ARGS...]
"""
import argparse
import csv
import datetime
import os
import socket
import subprocess
import sys
import time

TICKS = os.sysconf("SC_CLK_TCK")


def leer(ruta):
    try:
        with open(ruta) as f:
            return f.read()
    except OSError:
        return None


def tabla_procesos():
    """pid -> (ppid, instante de arranque, segundos de CPU propios)."""
    tabla = {}
    for nombre in os.listdir("/proc"):
        if not nombre.isdigit():
            continue
        texto = leer(f"/proc/{nombre}/stat")
        if texto is None:
            continue
        campos = texto.rsplit(")", 1)[1].split()
        tabla[int(nombre)] = (int(campos[1]), campos[19], (int(campos[11]) + int(campos[12])) / TICKS)
    return tabla


def con_descendientes(raices, tabla):
    hijos = {}
    for pid, (ppid, _, _) in tabla.items():
        hijos.setdefault(ppid, []).append(pid)
    vistos, pendientes = set(), [r for r in raices if r in tabla]
    while pendientes:
        pid = pendientes.pop()
        if pid not in vistos:
            vistos.add(pid)
            pendientes.extend(hijos.get(pid, []))
    return vistos


def pss_kb(pid):
    texto = leer(f"/proc/{pid}/smaps_rollup")
    if texto:
        for linea in texto.splitlines():
            if linea.startswith("Pss:"):
                return int(linea.split()[1])
    return 0


def disco_leido_bytes():
    total = 0
    for linea in (leer("/proc/diskstats") or "").splitlines():
        campos = linea.split()
        # Solo discos completos, para no sumar dos veces las particiones.
        if os.path.exists(f"/sys/block/{campos[2]}/device"):
            total += int(campos[5]) * 512
    return total


def carga():
    return float(leer("/proc/loadavg").split()[0])


def pid_de(archivo):
    texto = leer(archivo)
    if not texto:
        sys.exit(f"No se puede leer el PID de {archivo}")
    pid = int(texto.split()[0])
    if not os.path.exists(f"/proc/{pid}"):
        sys.exit(f"El proceso {pid} de {archivo} no esta corriendo")
    return pid


def corrida(args, raices, registro):
    inicial = tabla_procesos()
    previos = con_descendientes(raices, inicial)
    base = {(p, inicial[p][1]): inicial[p][2] for p in previos}
    ultimo = dict(base)
    pico_kb = 0
    disco0, carga0 = disco_leido_bytes(), carga()
    inicio = datetime.datetime.now().isoformat(timespec="seconds")
    with open(registro, "w") as log:
        t0 = time.monotonic()
        proceso = subprocess.Popen(args.comando, stdout=log, stderr=subprocess.STDOUT)
        while True:
            tabla = tabla_procesos()
            nodos = con_descendientes(raices, tabla)
            propios_comando = con_descendientes([proceso.pid], tabla)
            memoria = sum(pss_kb(p) for p in nodos | propios_comando)
            pico_kb = max(pico_kb, memoria)
            for p in nodos | propios_comando:
                if p != proceso.pid:
                    ultimo[(p, tabla[p][1])] = tabla[p][2]
            terminado, estado, uso = os.wait4(proceso.pid, os.WNOHANG)
            if terminado:
                break
            time.sleep(args.intervalo)
        segundos = time.monotonic() - t0
    # Lectura final: lo consumido por los nodos entre la ultima muestra y el final.
    tabla = tabla_procesos()
    for p in con_descendientes(raices, tabla):
        ultimo[(p, tabla[p][1])] = tabla[p][2]
    cpu_nodos = sum(v - base.get(k, 0.0) for k, v in ultimo.items())
    cpu = cpu_nodos + uso.ru_utime + uso.ru_stime
    codigo = os.waitstatus_to_exitcode(estado)
    proceso.returncode = codigo
    return {
        "inicio": inicio,
        "duracion_s": round(segundos, 3),
        "cpu_s": round(cpu, 2),
        "nucleos_usados_prom": round(cpu / segundos, 2) if segundos else 0,
        "cpu_pct_maquina": round(100 * cpu / segundos / os.cpu_count(), 1) if segundos else 0,
        "memoria_pico_pss_mb": round(max(pico_kb, 0) / 1024),
        "disco_leido_maquina_mb": round((disco_leido_bytes() - disco0) / 1e6),
        "carga_antes": carga0,
        "carga_despues": carga(),
        "codigo_salida": codigo,
    }


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--etiqueta", required=True)
    ap.add_argument("--salida", required=True)
    ap.add_argument("--repeticiones", type=int, default=3)
    ap.add_argument("--postgres", help="carpeta de datos del cluster propio (usa su postmaster.pid)")
    ap.add_argument("--pids", nargs="*", default=[], help="archivos .pid de los nodos que participan")
    ap.add_argument("--intervalo", type=float, default=0.2)
    ap.add_argument("--carga-max", type=float, default=1.5)
    ap.add_argument("--espera-max-s", type=int, default=1800)
    ap.add_argument("--carga-fin-max", type=float, default=0.0,
                    help="si se indica, marca la corrida cuando la carga final la alcanza; ojo: incluye la propia")
    ap.add_argument("comando", nargs=argparse.REMAINDER)
    args = ap.parse_args()
    if args.comando[:1] == ["--"]:
        args.comando = args.comando[1:]
    if not args.comando:
        ap.error("falta el comando despues de --")

    raices = [pid_de(a) for a in args.pids]
    if args.postgres:
        raices.append(pid_de(os.path.join(args.postgres, "postmaster.pid")))
    carpeta = os.path.dirname(os.path.abspath(args.salida))
    os.makedirs(carpeta, exist_ok=True)
    fallos = 0
    for r in range(1, args.repeticiones + 1):
        limite = time.monotonic() + args.espera_max_s
        while carga() >= args.carga_max and time.monotonic() < limite:
            time.sleep(10)
        nota = "carga_alta" if carga() >= args.carga_max else ""
        registro = os.path.join(carpeta, f"balance-{args.etiqueta}-r{r}-{int(time.time())}.log")
        print(f"[{r}/{args.repeticiones}] carga {carga():.2f}: midiendo...", flush=True)
        fila = corrida(args, raices, registro)
        if args.carga_fin_max and fila["carga_despues"] >= args.carga_fin_max:
            nota = (nota + ";" if nota else "") + "carga_alta_al_terminar"
        fila = {"etiqueta": args.etiqueta, "host": socket.gethostname(), "repeticion": r, **fila,
                "nota": nota, "registro": os.path.basename(registro)}
        nuevo = not os.path.exists(args.salida)
        with open(args.salida, "a", newline="") as f:
            w = csv.DictWriter(f, fieldnames=list(fila))
            if nuevo:
                w.writeheader()
            w.writerow(fila)
        print("   " + " | ".join(f"{k}={v}" for k, v in fila.items() if k not in ("etiqueta", "host")), flush=True)
        fallos += fila["codigo_salida"] != 0
    sys.exit(1 if fallos else 0)


if __name__ == "__main__":
    main()
