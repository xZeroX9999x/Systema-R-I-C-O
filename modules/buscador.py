"""
Buscador: analiza CUALQUIER acción/ETF de Yahoo Finance con los parámetros del bot.
Solo lectura: no envía correo, no escribe en la BD ni en historico_decisiones.csv.
"""

import logging
import os
import sqlite3
from typing import Any, Dict, List, Optional, Tuple

import yfinance as yf

from . import config, state, technical, allocation, buffett_engine

logger = logging.getLogger(__name__)

_regimen_cache: Optional[Dict[str, Any]] = None
_posiciones_cache: Optional[Dict[str, Dict]] = None

MENSAJE_SIN_DATOS = ("Sin datos suficientes en Yahoo Finance "
                     "(ETF necesita ≥1 año de historia, acción ≥50 días)")


# ---------------------------------------------------------------------------
# Resolución de consultas
# ---------------------------------------------------------------------------
def resolver_consulta(consulta: str, max_resultados: int = 8) -> List[Dict[str, str]]:
    """Busca candidatos (acciones/ETFs) en Yahoo Finance por ticker o nombre."""
    consulta = (consulta or "").strip()
    if not consulta:
        return []

    candidatos: List[Dict[str, str]] = []
    try:
        quotes = yf.Search(consulta, max_results=max_resultados).quotes or []
        for q in quotes:
            qtipo = str(q.get("quoteType", "")).upper()
            if qtipo == "EQUITY":
                tipo = "ACCION"
            elif qtipo == "ETF":
                tipo = "ETF"
            else:
                continue
            simbolo = q.get("symbol")
            if not simbolo:
                continue
            candidatos.append({
                "simbolo": simbolo,
                "nombre": q.get("shortname") or q.get("longname") or "",
                "tipo": tipo,
                "bolsa": q.get("exchDisp") or q.get("exchange") or "",
            })
    except Exception as e:
        logger.warning(f"Búsqueda fallida para '{consulta}': {e}")
        candidatos = []

    if not candidatos and " " not in consulta:
        try:
            info = yf.Ticker(consulta.upper()).info or {}
            qtipo = str(info.get("quoteType", "")).upper()
            if qtipo in ("EQUITY", "ETF"):
                candidatos.append({
                    "simbolo": consulta.upper(),
                    "nombre": info.get("shortName") or info.get("longName") or "",
                    "tipo": "ACCION" if qtipo == "EQUITY" else "ETF",
                    "bolsa": info.get("exchange") or "",
                })
        except Exception as e:
            logger.debug(f"Ticker directo fallido para '{consulta}': {e}")
            return []

    # Coincidencia exacta primero
    exactos = [c for c in candidatos if c["simbolo"].lower() == consulta.lower()]
    otros = [c for c in candidatos if c not in exactos]
    return exactos + otros


# ---------------------------------------------------------------------------
# Contexto (cacheado por sesión)
# ---------------------------------------------------------------------------
def obtener_regimen() -> Dict[str, Any]:
    """Régimen de mercado según VT (una sola llamada por sesión)."""
    global _regimen_cache
    if _regimen_cache is None:
        _regimen_cache = technical.detectar_regimen_mercado(technical.analizar_etf("VT"))
    return _regimen_cache


def cargar_posiciones() -> Dict[str, Dict]:
    """Posiciones propias (BD en solo lectura + CSV). Cacheado por sesión."""
    global _posiciones_cache
    if _posiciones_cache is not None:
        return _posiciones_cache

    posiciones: Dict[str, Dict] = {}
    try:
        ruta = config.load_settings()["DB_PATH"]
        if os.path.isfile(ruta):
            con = sqlite3.connect(f"file:{ruta}?mode=ro", uri=True)
            try:
                filas = con.execute(
                    "SELECT ticker, precio_compra, fecha_compra "
                    "FROM posiciones WHERE estado='ACTIVA'"
                ).fetchall()
            finally:
                con.close()
            for ticker, precio, fecha in filas:
                posiciones[ticker] = {"precio_compra": precio, "fecha_compra": fecha}
    except Exception as e:
        logger.warning(f"No se pudo leer la BD de posiciones: {e}")
        posiciones = {}

    try:
        _posiciones_cache = state.get_historico_compras(posiciones, config.CSV_HISTORICO)
    except Exception as e:
        logger.warning(f"No se pudo leer el histórico de compras: {e}")
        _posiciones_cache = {}
    return _posiciones_cache


# ---------------------------------------------------------------------------
# Criterios y monto
# ---------------------------------------------------------------------------
def evaluar_criterios(resultado: Dict[str, Any], tiene_posicion: bool = False) -> List[Tuple[str, str, Optional[bool]]]:
    """Lista de (nombre, detalle 'valor vs umbral', cumple)."""
    criterios: List[Tuple[str, str, Optional[bool]]] = []
    tipo = resultado.get("tipo")

    if tipo == "ACCION":
        rsi = resultado.get("rsi")
        criterios.append((
            "RSI diario permite comprar",
            f"{rsi} vs ≤ {config.ACCION_RSI_MAX_COMPRA}",
            rsi is not None and rsi <= config.ACCION_RSI_MAX_COMPRA))

        mom3 = resultado.get("momentum_3m")
        criterios.append((
            "Momentum 3m no es cuchillo cayendo",
            f"{mom3}% vs ≥ {config.ACCION_MOMENTUM_MIN_3M}%",
            mom3 is not None and mom3 >= config.ACCION_MOMENTUM_MIN_3M))

        dist = resultado.get("distancia_ma200")
        criterios.append((
            "Precio sobre MA200",
            f"{dist}% vs > 0%",
            dist is not None and dist > 0))

        vr = resultado.get("vol_ratio")
        criterios.append((
            "Volumen suficiente",
            f"{vr} vs ≥ {config.ACCION_VOLUMEN_MIN_RATIO}",
            vr is not None and vr >= config.ACCION_VOLUMEN_MIN_RATIO))

        rsi_venta = config.ACCION_VENTA_FASES["FASE_1"]["rsi"]
        criterios.append((
            "Sin alerta de venta (RSI)",
            f"{rsi} vs < {rsi_venta}",
            rsi is not None and rsi < rsi_venta))

        surge = resultado.get("surge_semanal")
        criterios.append((
            "Sin subida semanal excesiva",
            f"{surge}% vs < {config.ACCION_SURGE_PCT_SEMANAL}%",
            surge is not None and surge < config.ACCION_SURGE_PCT_SEMANAL))

        caida = resultado.get("caida_desde_compra")
        if not tiene_posicion or caida is None:
            criterios.append((
                "Trailing stop",
                f"sin posición propia (umbral {config.ACCION_TRAILING_STOP_PCT}%)",
                None))
        else:
            criterios.append((
                "Trailing stop",
                f"caída {caida}% vs {config.ACCION_TRAILING_STOP_PCT}%",
                not resultado.get("trailing_stop")))

    elif tipo == "ETF":
        rsi_m = resultado.get("rsi_mensual")
        criterios.append((
            "RSI mensual sin sobrecompra",
            f"{rsi_m} vs < {config.ETF_PAUSA_RSI_MENSUAL}",
            rsi_m is not None and rsi_m < config.ETF_PAUSA_RSI_MENSUAL))

        dist = resultado.get("distancia_ma200")
        criterios.append((
            "Distancia a MA200 razonable",
            f"{dist}% vs < {config.ETF_PAUSA_DIST_MA200_PCT}%",
            dist is not None and dist < config.ETF_PAUSA_DIST_MA200_PCT))

        tend = resultado.get("tendencia")
        criterios.append((
            "Tendencia no bajista",
            f"{tend} vs distinta de BAJISTA",
            tend != "BAJISTA"))

        for clave, etiqueta in (("momentum_6m", "Momentum 6m positivo"),
                                ("momentum_12m", "Momentum 12m positivo")):
            val = resultado.get(clave)
            criterios.append((etiqueta, f"{val}% vs > 0%", val is not None and val > 0))

    return criterios


def monto_sugerido(resultado: Dict[str, Any], tipo: str,
                   regimen: Dict[str, Any]) -> Tuple[int, str]:
    """Monto (CLP) que el bot sugeriría y su explicación."""
    if tipo == "ETF":
        if resultado.get("circuit_breaker"):
            return 0, "Circuit breaker activo: el bot no compraría este ETF."
        return (config.APORTE_ETF_MENSUAL,
                "Aporte mensual de ETF, si fuera el ETF con mejor score del mes.")

    if regimen.get("pausar_acciones"):
        return 0, f"Compras de acciones pausadas por el régimen de mercado" + (f": {regimen['mensaje']}" if regimen.get("mensaje") else "")
    if resultado.get("senal") != "COMPRAR":
        return 0, f"La señal es {resultado.get('senal')} (no COMPRAR)" + (f": {resultado['razon']}" if resultado.get("razon") else "")

    riesgo = config.load_settings()["RISK_TARGET"]
    bruto = allocation.calcular_monto_vol_target(
        resultado["precio"], resultado.get("volatilidad", 0), riesgo,
        config.APORTE_ACCIONES_MENSUAL)
    monto = int(round(min(max(bruto, config.MONTO_MINIMO_ACCION), config.ASIGNACION_ACCIONES[0])))
    return monto, "Por volatilidad objetivo, como 1.ª prioridad del mes."


# ---------------------------------------------------------------------------
# Análisis completo
# ---------------------------------------------------------------------------
def analizar(simbolo: str, tipo: str, nombre: str = "",
             incluir_buffett: bool = True) -> Dict[str, Any]:
    """Análisis completo de un símbolo con las reglas del bot."""
    posiciones = cargar_posiciones()

    if tipo == "ETF":
        tecnico = technical.analizar_etf(simbolo)
    else:
        tecnico = technical.analizar_accion(simbolo, posiciones)

    if not tecnico:
        return {"simbolo": simbolo, "tipo": tipo, "nombre": nombre,
                "error": MENSAJE_SIN_DATOS}

    buffett = None
    if tipo == "ACCION" and incluir_buffett:
        try:
            buffett = buffett_engine.analizar_filosofia_buffett(simbolo)
        except Exception as e:
            logger.warning(f"Buffett falló para {simbolo}: {e}")
            buffett = None

    regimen = obtener_regimen()

    posicion = None
    prop = posiciones.get(simbolo)
    if prop and prop.get("precio_compra"):
        try:
            pc = float(prop["precio_compra"])
            posicion = {
                "precio_compra": pc,
                "fecha_compra": prop.get("fecha_compra"),
                "resultado_pct": round((tecnico["precio"] / pc - 1) * 100, 2),
            }
        except (TypeError, ValueError, ZeroDivisionError):
            posicion = None

    monto, explicacion = monto_sugerido(tecnico, tipo, regimen)

    return {
        "simbolo": simbolo,
        "tipo": tipo,
        "nombre": nombre,
        "analisis": tecnico,
        "buffett": buffett,
        "regimen": regimen,
        "posicion": posicion,
        "criterios": evaluar_criterios(tecnico, posicion is not None),
        "monto_sugerido": monto,
        "explicacion_monto": explicacion,
        "en_portafolio": simbolo in config.ALL_TICKERS,
        "en_vigilancia": simbolo in config.ACCIONES_VIGILANCIA_BUFFETT,
    }


# ---------------------------------------------------------------------------
# Formato de salida
# ---------------------------------------------------------------------------
def _clp(valor: int) -> str:
    return f"${valor:,.0f}".replace(",", ".")


def _encabezado(res: Dict[str, Any]) -> List[str]:
    marcas = []
    if res.get("en_portafolio"):
        marcas.append("en el portafolio del bot")
    if res.get("en_vigilancia"):
        marcas.append("en vigilancia Buffett")
    extra = f" [{', '.join(marcas)}]" if marcas else ""
    nombre = f" — {res['nombre']}" if res.get("nombre") else ""
    return ["=" * 60, f"{res['simbolo']}{nombre} ({res['tipo']}){extra}", "=" * 60]


def formatear_reporte(res: Dict[str, Any]) -> str:
    """Reporte en texto plano de un análisis."""
    lineas = _encabezado(res)
    if res.get("error"):
        lineas.append(res["error"])
        return "\n".join(lineas)

    a = res["analisis"]
    lineas += ["", "SEÑAL DEL BOT",
               f"  {a.get('senal')}" + (f" — {a['razon']}" if a.get("razon") else ""),
               f"  Precio: {a.get('precio')} | RSI: {a.get('rsi')} | Score: {a.get('score')}"]

    lineas += ["", "CRITERIOS"]
    for nombre, detalle, cumple in res["criterios"]:
        marca = "·" if cumple is None else ("✔" if cumple else "✘")
        lineas.append(f"  {marca} {nombre}: {detalle}")

    lineas += ["", "POSICIÓN PROPIA"]
    pos = res.get("posicion")
    if pos:
        lineas.append(f"  Precio medio: {pos['precio_compra']:.2f} | "
                      f"Fecha: {pos['fecha_compra']} | Resultado: {pos['resultado_pct']}%")
    else:
        lineas.append("  No la tienes")

    b = res.get("buffett")
    if b:
        lineas += ["", "BUFFETT",
                   f"  Valor intrínseco: {b.get('valor_intrinseco')}",
                   f"  Margen de seguridad: {b.get('margen_seguridad')}%",
                   f"  Score: {b.get('score_buffett')} | Señal: {b.get('senal')}"]

    r = res.get("regimen") or {}
    lineas += ["", "RÉGIMEN DE MERCADO",
               f"  {r.get('estado')}" + (f" — {r['mensaje']}" if r.get("mensaje") else "")]

    lineas += ["", "MONTO SUGERIDO (CLP)",
               f"  {_clp(res['monto_sugerido'])} — {res['explicacion_monto']}",
               "", "Análisis automático con las reglas del bot; no es asesoría financiera."]
    return "\n".join(lineas)


def formatear_tabla(resultados: List[Dict[str, Any]]) -> str:
    """Tabla comparativa alineada de varios análisis."""
    cabecera = ["Ticker", "Tipo", "Precio", "RSI", "Mom 6m %", "Tendencia",
                "Score", "Señal", "Monto sug.", "¿La tienes?"]
    filas = [cabecera]
    for res in resultados:
        if res.get("error"):
            filas.append([res["simbolo"], res["tipo"], "-", "-", "-", "-", "-",
                          "SIN DATOS", "-", "-"])
            continue
        a = res["analisis"]
        filas.append([
            res["simbolo"], res["tipo"], str(a.get("precio")), str(a.get("rsi")),
            str(a.get("momentum_6m")), str(a.get("tendencia")), str(a.get("score")),
            str(a.get("senal")), _clp(res["monto_sugerido"]),
            "Sí" if res.get("posicion") else "No",
        ])
    anchos = [max(len(f[i]) for f in filas) for i in range(len(cabecera))]
    salida = []
    for n, fila in enumerate(filas):
        salida.append("  ".join(c.ljust(anchos[i]) for i, c in enumerate(fila)))
        if n == 0:
            salida.append("  ".join("-" * w for w in anchos))
    salida.append("")
    salida.append("Nota: el score de ETF y el de acción usan escalas distintas.")
    return "\n".join(salida)
