"""Analiza las carpetas que produce correr-experimento.sh y genera las tablas y graficas de la Seccion 5.

Uso (en el portatil, con pandas y matplotlib):
    python analizar_experimentos.py <carpeta-monolith> [<carpeta-distributed> ...] [--salida analisis]

Cada carpeta trae corridas.csv y una subcarpeta por corrida con resultados/simulador-resumen.csv,
resultados/simulador-llamadas-*.csv y vmstat.log (o duracion_ms.txt en el balance).

Salida:
    resumen-ingesta.csv / .md    media y desviacion por implementacion, escenario y parametro
    resumen-balance.csv / .md    duracion, CPU y memoria del analisis anual
    corridas-detalle.csv         una fila por corrida (para rastrear cada cifra del informe)
    *.png                        graficas
"""

from __future__ import annotations

import argparse
import sys
from pathlib import Path

import matplotlib

matplotlib.use("Agg")
import matplotlib.pyplot as plt  # noqa: E402
from matplotlib.ticker import FuncFormatter, LogLocator, NullFormatter  # noqa: E402
import pandas as pd  # noqa: E402

# Paleta categorica validada (dataviz, validate_palette.js: CVD y vision normal PASS). El naranja queda bajo 3:1
# sobre blanco, por eso cada serie lleva ademas su propio marcador y cada grafica tiene su tabla.
# Las series son variantes de despliegue (la etiqueta de condiciones.txt), no solo implementaciones: la distribuida
# en 1 PC y en 4 PC se grafican por separado. "distributed" es la etiqueta por defecto (corridas en 1 PC).
ESTILO = {
    "monolith": {"color": "#257de0", "marcador": "o", "nombre": "Monolito"},
    "distributed": {"color": "#f47230", "marcador": "s", "nombre": "Distribuida"},
    "distribuida-1pc": {"color": "#f47230", "marcador": "s", "nombre": "Distribuida (1 PC)"},
    "distribuida-4pc": {"color": "#00b894", "marcador": "^", "nombre": "Distribuida (4 PC)"},
}
TEXTO = "#191919"
TEXTO_SECUNDARIO = "#666666"
REJILLA = "#e6e6e6"
REFERENCIA = "#9c9c9c"


# ------------------------------------------------------------------ lectura

def leer_etiqueta(carpeta: Path) -> str | None:
    """Etiqueta de la variante (condiciones.txt). Las carpetas anteriores a --etiqueta no la traen."""
    condiciones = carpeta / "condiciones.txt"
    if condiciones.exists():
        for linea in condiciones.read_text(encoding="utf-8").splitlines():
            if linea.startswith("etiqueta="):
                return linea.split("=", 1)[1].strip() or None
    return None


def leer_corridas(carpeta: Path) -> pd.DataFrame:
    corridas = pd.read_csv(carpeta / "corridas.csv", dtype={"parametro": str})
    etiqueta = leer_etiqueta(carpeta)
    filas = []
    for _, c in corridas.iterrows():
        dir_corrida = carpeta / c["corrida"]
        fila = c.to_dict()
        # "target" agrupa tablas y graficas: se usa la variante; la implementacion queda en su propia columna.
        fila["implementacion"] = c["target"]
        fila["target"] = etiqueta or c["target"]
        fila["carpeta"] = str(dir_corrida)
        resumen = dir_corrida / "resultados" / "simulador-resumen.csv"
        if resumen.exists():
            r = pd.read_csv(resumen).iloc[-1]
            for col in ["tasa_objetivo_dps", "segundos", "enviados", "aceptados", "duplicados", "rechazados",
                        "perdidos", "reintentos", "criticos_enviados", "criticos_confirmados", "throughput_dps",
                        "success_rate", "missing_rate", "p50_us", "p95_us", "p99_us", "max_us"]:
                fila[col] = r[col]
        if c["escenario"] == "fallo":
            fila["corte_dentro"] = corte_dentro(dir_corrida / "eventos.txt", c["inicio"], c["fin"])
        duracion = dir_corrida / "duracion_ms.txt"
        if duracion.exists():
            fila["balance_s"] = int(duracion.read_text().strip()) / 1000
        fila.update(leer_vmstat(dir_corrida / "vmstat.log"))
        filas.append(fila)
    return pd.DataFrame(filas)


def corte_dentro(eventos: Path, inicio: int, fin: int) -> bool:
    """El corte del fallo inducido cuenta solo si se detuvo el destino mientras corria el simulador. Antes del
    2026-11-28 el temporizador podia dispararse durante la espera de calma, y la corrida se media sin corte."""
    if not eventos.exists():
        return False
    for linea in eventos.read_text().splitlines():
        partes = linea.split()
        if len(partes) == 2 and partes[1] == "detener":
            return int(inicio) <= int(partes[0]) // 1000 <= int(fin)
    return False


def leer_vmstat(archivo: Path) -> dict:
    """CPU usada (us + sy) promedio y pico de toda la maquina. La memoria libre de vmstat no se usa:
    Linux ocupa la RAM libre como cache y el numero no indica presion de memoria."""
    if not archivo.exists():
        return {}
    lineas = [l.split() for l in archivo.read_text().splitlines() if l.strip()]
    cabecera = next((l for l in lineas if "us" in l and "sy" in l), None)
    if cabecera is None:
        return {}
    datos = [l for l in lineas if l[0].isdigit() and len(l) == len(cabecera)]
    if len(datos) < 2:
        return {}
    df = pd.DataFrame(datos[1:], columns=cabecera).astype(float)  # la primera muestra es el promedio desde el arranque
    cpu = df["us"] + df["sy"]
    return {"cpu_prom_pct": cpu.mean(), "cpu_pico_pct": cpu.max()}


def media_sd(serie: pd.Series, decimales: int = 1) -> str:
    serie = serie.dropna()
    if serie.empty:
        return "-"
    if len(serie) == 1:
        return f"{serie.iloc[0]:.{decimales}f}"
    return f"{serie.mean():.{decimales}f} ± {serie.std(ddof=1):.{decimales}f}"


def tabla_md(df: pd.DataFrame) -> str:
    cab = "| " + " | ".join(df.columns) + " |"
    sep = "|" + "|".join("---" for _ in df.columns) + "|"
    filas = ["| " + " | ".join(str(v) for v in fila) + " |" for fila in df.itertuples(index=False)]
    return "\n".join([cab, sep, *filas]) + "\n"


# ------------------------------------------------------------------ tablas

def hilos_de(parametro) -> float:
    """'32hilos' -> 32; cualquier otro parametro -> 0."""
    texto = str(parametro)
    return float(texto[:-5]) if texto.endswith("hilos") and texto[:-5].isdigit() else 0.0


def resumir_ingesta(det: pd.DataFrame) -> pd.DataFrame:
    ing = det[det["escenario"] != "balance"].copy()
    if ing.empty:
        return pd.DataFrame()
    for p in ["p50", "p95", "p99"]:
        ing[f"{p}_ms"] = ing[f"{p}_us"] / 1000
    filas = []
    orden = {"nominal": 0, "rafaga": 1, "concurrencia": 2, "criticos": 3, "fallo": 4}
    for (target, esc, par), g in ing.groupby(["target", "escenario", "parametro"], sort=False):
        filas.append({
            "Implementación": ESTILO.get(target, {}).get("nombre", target),
            "Escenario": esc,
            "Parámetro": par,
            "n": len(g),
            "Tasa pedida (dps)": f"{g['tasa_objetivo_dps'].mean():.0f}",
            "Throughput (dps)": media_sd(g["throughput_dps"]),
            "Success rate": media_sd(g["success_rate"], 4),
            "Missing rate": media_sd(g["missing_rate"], 4),
            "p50 (ms)": media_sd(g["p50_ms"]),
            "p95 (ms)": media_sd(g["p95_ms"]),
            "p99 (ms)": media_sd(g["p99_ms"]),
            "Críticos confirmados": f"{int(g['criticos_confirmados'].sum())} de {int(g['criticos_enviados'].sum())}",
            "CPU prom. (%)": media_sd(g.get("cpu_prom_pct", pd.Series(dtype=float))),
            "Carga antes": media_sd(g["carga_antes"], 2),
            "_orden": (target, orden.get(esc, 9), g["tasa_objetivo_dps"].mean(), hilos_de(par)),
        })
    return pd.DataFrame(filas).sort_values("_orden").drop(columns="_orden")


def resumir_balance(det: pd.DataFrame, lecturas: int) -> pd.DataFrame:
    bal = det[det["escenario"] == "balance"]
    filas = []
    for target, g in bal.groupby("target", sort=False):
        filas.append({
            "Implementación": ESTILO.get(target, {}).get("nombre", target),
            "n": len(g),
            "Duración (s)": media_sd(g["balance_s"]),
            # La primera corrida tras un rato sin balance lee el almacen con la cache de paginas fria y puede tardar
            # 20 veces mas; la mediana y el rango lo dejan a la vista en vez de esconderlo en la desviacion.
            "Mediana (s)": f"{g['balance_s'].median():.1f}",
            "Mín – máx (s)": f"{g['balance_s'].min():.1f} – {g['balance_s'].max():.1f}",
            f"Filas/s ({miles(lecturas)} filas)": media_sd(lecturas / g["balance_s"], 0),
            "CPU prom. (%)": media_sd(g.get("cpu_prom_pct", pd.Series(dtype=float))),
            "CPU pico (%)": media_sd(g.get("cpu_pico_pct", pd.Series(dtype=float))),
            "Carga antes": media_sd(g["carga_antes"], 2),
        })
    return pd.DataFrame(filas)


def miles(n: int) -> str:
    return f"{n:,}".replace(",", ".")


# ------------------------------------------------------------------ graficas

def ejes_limpios(ax, titulo: str, xlabel: str, ylabel: str) -> None:
    ax.set_title(titulo, loc="left", fontsize=12, color=TEXTO, pad=10)
    ax.set_xlabel(xlabel, color=TEXTO_SECUNDARIO)
    ax.set_ylabel(ylabel, color=TEXTO_SECUNDARIO)
    ax.grid(True, color=REJILLA, linewidth=0.8)
    ax.set_axisbelow(True)
    for lado in ["top", "right"]:
        ax.spines[lado].set_visible(False)
    for lado in ["left", "bottom"]:
        ax.spines[lado].set_color(REJILLA)
    ax.tick_params(colors=TEXTO_SECUNDARIO)


def numero(v: float) -> str:
    """1234.5 -> '1.235' (separador de miles con punto, como en el informe)."""
    return f"{v:,.0f}".replace(",", ".")


def eje_tasas_log(ax, tasas) -> None:
    """Eje x logaritmico con marcas solo en las tasas medidas, escritas como numeros normales."""
    ax.set_xscale("log")
    ax.set_xticks(sorted(tasas))
    ax.xaxis.set_major_formatter(FuncFormatter(lambda v, _: numero(v)))
    ax.xaxis.set_minor_formatter(NullFormatter())


def serie_por_tasa(det: pd.DataFrame, columna: str, escala: float = 1.0) -> dict:
    """Media y desviacion de una columna por implementacion y tasa pedida (nominal + rafagas)."""
    datos = det[det["escenario"].isin(["nominal", "rafaga"])].copy()
    datos["valor"] = datos[columna] / escala
    salida = {}
    for target, g in datos.groupby("target", sort=False):
        agg = g.groupby("tasa_objetivo_dps")["valor"].agg(["mean", "std"]).fillna(0).sort_index()
        salida[target] = agg
    return salida


def dibujar_series(ax, series: dict) -> None:
    for target, agg in series.items():
        e = ESTILO.get(target, {"color": TEXTO, "marcador": "o", "nombre": target})
        ax.errorbar(agg.index, agg["mean"], yerr=agg["std"], color=e["color"], marker=e["marcador"],
                    markersize=7, linewidth=2, capsize=3, label=e["nombre"],
                    markeredgecolor="white", markeredgewidth=1.5)
        x, y = agg.index[-1], agg["mean"].iloc[-1]
        ax.annotate(numero(y), (x, y), textcoords="offset points", xytext=(8, 0),
                    va="center", fontsize=9, color=TEXTO)


def grafica_throughput(det: pd.DataFrame, salida: Path) -> None:
    series = serie_por_tasa(det, "throughput_dps")
    if not series:
        return
    fig, ax = plt.subplots(figsize=(8, 5), dpi=200)
    tasas = sorted({t for agg in series.values() for t in agg.index})
    ax.plot(tasas, tasas, linestyle="--", color=REFERENCIA, linewidth=1.2, label="Ideal (todo lo pedido)")
    dibujar_series(ax, series)
    eje_tasas_log(ax, tasas)
    ax.yaxis.set_major_formatter(FuncFormatter(lambda v, _: f"{v:g}".replace(".", ",")))
    ax.set_ylim(bottom=0)
    ejes_limpios(ax, "Throughput real frente a la tasa pedida", "Tasa pedida (datagramas/s, escala log)",
                 "Datagramas confirmados por segundo")
    ax.legend(frameon=False, loc="upper left")
    fig.tight_layout()
    fig.savefig(salida / "throughput-vs-tasa.png")
    plt.close(fig)


def grafica_latencia(det: pd.DataFrame, salida: Path) -> None:
    percentiles = [("p50_us", "p50"), ("p95_us", "p95"), ("p99_us", "p99")]
    if not serie_por_tasa(det, "p50_us"):
        return
    fig, ejes = plt.subplots(1, 3, figsize=(13, 4.5), dpi=200, sharey=True)
    tasas = {t for agg in serie_por_tasa(det, "p50_us").values() for t in agg.index}
    for ax, (col, nombre) in zip(ejes, percentiles):
        dibujar_series(ax, serie_por_tasa(det, col, escala=1000))
        eje_tasas_log(ax, tasas)
        ax.set_yscale("log")
        ax.yaxis.set_major_locator(LogLocator(base=10, subs=(1.0, 2.0, 5.0)))
        ax.yaxis.set_major_formatter(FuncFormatter(lambda v, _: f"{v:g}".replace(".", ",")))
        ax.yaxis.set_minor_formatter(NullFormatter())
        ejes_limpios(ax, f"Latencia {nombre}", "Tasa pedida (dps, log)", "Milisegundos (log)" if ax is ejes[0] else "")
    ejes[0].legend(frameon=False, loc="upper left")
    fig.suptitle("Latencia de extremo a extremo (envío → ACK) por tasa pedida", x=0.01, ha="left",
                 fontsize=13, color=TEXTO)
    fig.tight_layout()
    fig.savefig(salida / "latencia-vs-tasa.png")
    plt.close(fig)


def grafica_concurrencia(det: pd.DataFrame, salida: Path) -> None:
    """Rafaga de 5.000/s con 8, 32 y 64 hilos del simulador: throughput y p95 por numero de hilos."""
    con = det[det["escenario"] == "concurrencia"].copy()
    if con.empty:
        return
    con["hilos"] = con["parametro"].map(hilos_de)
    con["p95_ms"] = con["p95_us"] / 1000
    fig, ejes = plt.subplots(1, 2, figsize=(12, 4.5), dpi=200)
    for ax, (col, titulo, ylabel) in zip(ejes, [
            ("throughput_dps", "Throughput", "Datagramas confirmados por segundo"),
            ("p95_ms", "Latencia p95", "Milisegundos")]):
        series = {t: g.groupby("hilos")[col].agg(["mean", "std"]).fillna(0).sort_index()
                  for t, g in con.groupby("target", sort=False)}
        dibujar_series(ax, series)
        hilos = sorted(con["hilos"].unique())
        ax.set_xscale("log", base=2)
        ax.set_xticks(hilos)
        ax.xaxis.set_major_formatter(FuncFormatter(lambda v, _: numero(v)))
        ax.xaxis.set_minor_formatter(NullFormatter())
        ax.yaxis.set_major_formatter(FuncFormatter(lambda v, _: f"{v:g}".replace(".", ",")))
        ax.set_ylim(bottom=0)
        ax.margins(x=0.12)
        ejes_limpios(ax, titulo, "Hilos del simulador (datagramas en vuelo)", ylabel)
    ejes[0].legend(frameon=False, loc="upper left")
    fig.suptitle("Concurrencia: ráfaga de 5.000/s pedidos con más emisores simultáneos", x=0.01, ha="left",
                 fontsize=13, color=TEXTO)
    fig.tight_layout()
    fig.savefig(salida / "concurrencia.png")
    plt.close(fig)


def grafica_balance(det: pd.DataFrame, salida: Path, lecturas: int) -> None:
    """Mediana con el rango min-max: la primera corrida con la cache de paginas fria es mucho mas lenta y una media
    con desviacion la esconderia (o daria una barra de error bajo cero). Escala log: van de 1 s a 3 min."""
    if "balance_s" not in det:
        return
    bal = det[det["escenario"] == "balance"].dropna(subset=["balance_s"])
    if bal.empty:
        return
    agg = bal.groupby("target", sort=False)["balance_s"].agg(["median", "min", "max", "count"])
    fig, ax = plt.subplots(figsize=(5.5, 4.5), dpi=200)
    nombres = [ESTILO.get(t, {}).get("nombre", t) for t in agg.index]
    colores = [ESTILO.get(t, {}).get("color", TEXTO) for t in agg.index]
    errores = [agg["median"] - agg["min"], agg["max"] - agg["median"]]
    barras = ax.bar(nombres, agg["median"], yerr=errores, color=colores, width=0.4, capsize=4,
                    edgecolor="white", linewidth=2, error_kw={"color": TEXTO, "linewidth": 1})
    for b, (_, fila) in zip(barras, agg.iterrows()):
        rango = f"{fila['min']:.1f}–{fila['max']:.1f}" if fila["count"] > 1 else ""
        ax.annotate(f"{fila['median']:.1f} s\n{rango} (n={int(fila['count'])})",
                    (b.get_x() + b.get_width() / 2, fila["max"]),
                    textcoords="offset points", xytext=(0, 5), ha="center", fontsize=8, color=TEXTO)
    ejes_limpios(ax, f"Análisis anual: balance de {miles(lecturas)} lecturas", "",
                 "Segundos, mediana y mín–máx (log)")
    ax.set_yscale("log")
    ax.yaxis.set_major_formatter(FuncFormatter(lambda v, _: f"{v:g}".replace(".", ",")))
    ax.set_ylim(0.3, agg["max"].max() * 4)
    fig.tight_layout()
    fig.savefig(salida / "balance-anual.png")
    plt.close(fig)


def grafica_fallo(det: pd.DataFrame, salida: Path) -> None:
    """Datagramas confirmados por segundo durante la corrida de fallo (primera repeticion de cada destino).
    Un panel por variante: cada una tiene su propio intervalo de corte."""
    fallos = det[(det["escenario"] == "fallo") & (det["repeticion"] == 1)].drop_duplicates("target")
    if fallos.empty:
        return
    fig, ejes = plt.subplots(len(fallos), 1, figsize=(9, 2.2 * len(fallos) + 0.6), dpi=200,
                             sharex=True, sharey=True, squeeze=False)
    ymax = 0
    for ax, (_, c) in zip(ejes[:, 0], fallos.iterrows()):
        dir_corrida = Path(c["carpeta"])
        e = ESTILO.get(c["target"], {"color": TEXTO, "nombre": c["target"]})
        llamadas = sorted((dir_corrida / "resultados").glob("simulador-llamadas-*.csv"))
        if not llamadas:
            continue
        ll = pd.read_csv(llamadas[0])
        t0 = ll["inicio_ms"].min()
        ll["segundo"] = ((ll["inicio_ms"] - t0) // 1000).astype(int)
        ok = ll[ll["resultado"] == "ok"].groupby("segundo")["tamano_lote"].sum()
        ok = ok.reindex(range(ll["segundo"].max() + 1), fill_value=0)
        ymax = max(ymax, ok.max())
        ax.plot(ok.index, ok.values, color=e["color"], linewidth=2)
        eventos = dir_corrida / "eventos.txt"
        if eventos.exists():
            marcas = dict(l.split()[::-1] for l in eventos.read_text().splitlines() if l.strip())
            if "detener" in marcas and "listo" in marcas:
                ini = (int(marcas["detener"]) - t0) / 1000
                fin = (int(marcas["listo"]) - t0) / 1000
                ax.axvspan(ini, fin, color=REJILLA, zorder=0)
                ax.annotate(f"detenido {fin - ini:.0f} s\n(hasta confirmar el arranque)", ((ini + fin) / 2, 1),
                            xycoords=("data", "axes fraction"), ha="center", va="top", fontsize=8,
                            color=TEXTO_SECUNDARIO)
        ejes_limpios(ax, e["nombre"], "", "Confirmados/s")
        ax.title.set_fontsize(10)
    ejes[0, 0].set_ylim(0, ymax * 1.35)
    ejes[-1, 0].set_xlabel("Segundos desde el inicio", color=TEXTO_SECUNDARIO)
    fig.suptitle("Fallo inducido: datagramas confirmados por segundo (corte de 10 s)", x=0.02, ha="left",
                 color=TEXTO)
    fig.tight_layout()
    fig.savefig(salida / "fallo-inducido.png")
    plt.close(fig)


# ------------------------------------------------------------------ principal

def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("carpetas", nargs="+", type=Path)
    ap.add_argument("--salida", type=Path, default=Path("analisis-experimentos"))
    ap.add_argument("--carga-fin-max", type=float, default=3.0,
                    help="carga al terminar a partir de la cual una corrida se excluye (por defecto 3)")
    ap.add_argument("--lecturas", type=int, default=151_372_800,
                    help="filas del historico del balance (muestra: 151372800; dataset completo: 756864000)")
    args = ap.parse_args()

    det = pd.concat([leer_corridas(c) for c in args.carpetas], ignore_index=True)
    args.salida.mkdir(parents=True, exist_ok=True)
    det.to_csv(args.salida / "corridas-detalle.csv", index=False)

    # Corridas que no se usan en tablas ni graficas: error, carga alta al empezar (nota del script) o carga alta
    # al terminar (otro usuario empezo a cargar la maquina en plena corrida). Quedan listadas en excluidas.csv.
    # Tambien se excluye el fallo inducido cuyo corte no cayo dentro de la corrida.
    corte_fuera = (det["escenario"] == "fallo") & ~det.get("corte_dentro", pd.Series(True, index=det.index)).fillna(False).astype(bool)
    contaminada = (det["nota"].fillna("").str.contains("carga_alta") | (det["estado"] != "ok")
                   | (det["carga_despues"] >= args.carga_fin_max) | corte_fuera)
    excluidas = det[contaminada]
    excluidas.to_csv(args.salida / "excluidas.csv", index=False)
    if not excluidas.empty:
        print(f"AVISO: se excluyen {len(excluidas)} corridas con error o carga alta: "
              f"{', '.join(excluidas['corrida'])}. Repitalas con la maquina en calma.", file=sys.stderr)
    det = det[~contaminada]

    ingesta = resumir_ingesta(det)
    balance = resumir_balance(det, args.lecturas)
    for nombre, tabla in [("resumen-ingesta", ingesta), ("resumen-balance", balance)]:
        if not tabla.empty:
            tabla.to_csv(args.salida / f"{nombre}.csv", index=False)
            (args.salida / f"{nombre}.md").write_text(tabla_md(tabla), encoding="utf-8")
            print(f"\n## {nombre}\n\n{tabla_md(tabla)}")

    grafica_throughput(det, args.salida)
    grafica_latencia(det, args.salida)
    grafica_concurrencia(det, args.salida)
    grafica_balance(det, args.salida, args.lecturas)
    grafica_fallo(det, args.salida)
    print(f"Tablas y graficas en {args.salida}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
