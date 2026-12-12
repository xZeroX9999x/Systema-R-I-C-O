# ============================================================================
#  MÓDULO 1 — CONFIGURACIÓN COMPLETA Y CONSTANTES
# ============================================================================

import os
import logging
from typing import Dict, Any

# Configuración de logging
def setup_logging():
    """Configura el sistema de logging para el proyecto"""
    logging.basicConfig(
        level=logging.INFO,
        format='%(asctime)s - %(name)s - %(levelname)s - %(message)s',
        datefmt='%Y-%m-%d %H:%M:%S',
        handlers=[
            logging.StreamHandler(),
            logging.FileHandler("rico_bot.log", encoding='utf-8')
        ]
    )
    logging.getLogger('yfinance').setLevel(logging.WARNING)


def load_settings() -> Dict[str, Any]:
    """Carga configuración con manejo robusto de variables vacías."""
    
    def _get_int(key: str, default: int) -> int:
        val = os.environ.get(key, "").strip()
        if not val:
            return default
        try:
            return int(val)
        except ValueError:
            logging.getLogger(__name__).warning(
                f"Valor inválido para {key}='{val}', usando default={default}"
            )
            return default

    def _get_float(key: str, default: float) -> float:
        val = os.environ.get(key, "").strip()
        if not val:
            return default
        try:
            return float(val)
        except ValueError:
            logging.getLogger(__name__).warning(
                f"Valor inválido para {key}='{val}', usando default={default}"
            )
            return default

    return {
        'EMAIL_DESTINO':    os.environ.get("EMAIL_DESTINO", "").strip(),
        'EMAIL_USUARIO':    os.environ.get("EMAIL_USUARIO", "").strip(),
        'EMAIL_PASSWORD':   os.environ.get("EMAIL_PASSWORD", ""),
        'SMTP_SERVER':      os.environ.get("SMTP_SERVER", "smtp.gmail.com").strip(),
        'SMTP_PORT':        _get_int("SMTP_PORT", 587),
        'USD_CLP_FALLBACK': _get_float("USD_CLP_FALLBACK", 950.0),
        'LLM_API_KEY':      os.environ.get("LLM_API_KEY", "").strip(),
        'LLM_MODEL':        os.environ.get("LLM_MODEL", "Qwen3.7-Max").strip(),
        'COMISION':         _get_float("COMISION", 0.0015),
        'RISK_TARGET':      _get_float("RISK_TARGET", 0.02),
        'DB_PATH':          os.environ.get("DB_PATH", "db/posiciones.db").strip(),
    }


# ============================================================================
#  CONSTANTES DE CONFIGURACIÓN DEL BOT
# ============================================================================

# Clasificación de activos del portafolio operativo habitual
# VT ya contiene ~60 % de EE. UU.; BND aporta renta fija. Con "mejor score del mes"
# el ETF elegido funciona como momentum dual acciones/bonos.
ETFS_CORE = ["VT", "BND"]
ACCIONES_TACTICAS = ["NVDA", "IBIT", "CGW", "TTWO", "BBAI"]
ALL_TICKERS = ETFS_CORE + ACCIONES_TACTICAS

# Acciones bajo observación estricta de Valor Intrínseco (Filosofía Warren Buffett)
ACCIONES_VIGILANCIA_BUFFETT = ["AAPL", "MSFT", "GOOGL", "AMZN", "KO", "BRK-B", "COST", "V"]

# Presupuesto y asignación monetaria mensual
PRESUPUESTO_MENSUAL = 50000
APORTE_ETF_MENSUAL = 30000
APORTE_ACCIONES_MENSUAL = 17500
APORTE_CASH_MENSUAL = 2500
# Tope por acción según prioridad (1.ª, 2.ª). La 2.ª además queda limitada por lo que
# dejó la 1.ª, así que la volatilidad decide el reparto dentro de APORTE_ACCIONES_MENSUAL.
ASIGNACION_ACCIONES = [12500, 10000]
MONTO_MINIMO_ACCION = 5000

# Concentración y reserva
MAX_PESO_ACCION = 0.10          # tope de peso por acción individual en la cartera
RESERVA_CAIDA_VT_PCT = 15.0     # desplegar la reserva en VT si cae >= 15 % desde su máximo de 52 semanas

# Parámetros ETFs (largo plazo)
ETF_MOMENTUM_CORTO_MESES = 6
ETF_MOMENTUM_LARGO_MESES = 12
ETF_PAUSA_RSI_MENSUAL = 80
ETF_PAUSA_DIST_MA200_PCT = 25

# Parámetros acciones (táctico)
ACCION_RSI_MAX_COMPRA = 60
ACCION_MOMENTUM_MIN_3M = -10
ACCION_VOLUMEN_MIN_RATIO = 0.6
ACCION_SURGE_PCT_SEMANAL = 15.0
ACCION_SURGE_RSI_MIN = 70
ACCION_TRAILING_STOP_PCT = 15.0

# Niveles de riesgo por ATR (solo informativos; no alteran la señal)
ATR_PERIODO_STOP = 14        # ATR del stop inicial
ATR_PERIODO_TRAILING = 22    # ATR del stop chandelier
ATR_MULT_STOP_INICIAL = 2.0  # stop inicial = compra - 2 x ATR
ATR_MULT_TRAILING = 3.0      # chandelier = máximo - 3 x ATR
OBJETIVO_R_PARCIAL = 2.0     # objetivo de venta parcial en múltiplos de R
VENTA_PARCIAL_PCT = 33       # % a vender al alcanzar el objetivo
ATR_RSI_SALIDA = 80          # salida por RSI en la estrategia "atr" del backtest comparativo

# Variantes de backtest, no usadas en vivo
E1_RETROCESO_MIN_PCT = 5.0    # variante de backtest, no usada en vivo: retroceso mínimo bajo el máximo de cierres
E1_RETROCESO_MAX_PCT = 15.0   # variante de backtest, no usada en vivo: retroceso máximo
E1_VENTANA_MAXIMO = 63        # variante de backtest, no usada en vivo: días del máximo de cierres
E1_RSI_MIN = 35               # variante de backtest, no usada en vivo
E1_RSI_MAX = 55               # variante de backtest, no usada en vivo
E1_MA_RAPIDA = 50             # variante de backtest, no usada en vivo: MA50 > MA200
FUERZA_REL_DIAS = 126         # variante de backtest, no usada en vivo: ventana de fuerza relativa vs VT
S1_DIAS_BAJO_MA200 = 3        # variante de backtest, no usada en vivo: cierres seguidos bajo MA200 para salir

ACCION_VENTA_FASES = {
    "FASE_1": {"rsi": 72, "vender_pct": 25, "etiqueta": "Reducir 25% — RSI caliente"},
    "FASE_2": {"rsi": 78, "vender_pct": 35, "etiqueta": "Reducir 35% — RSI sobrecalentado"},
    "FASE_3": {"rsi": 85, "vender_pct": 50, "etiqueta": "Reducir 50% — RSI extremo"},
}

# Histórico de decisiones (se versiona en git; fuente de verdad de compras previas)
CSV_HISTORICO = "historico_decisiones.csv"
CSV_OPERACIONES = "operaciones.csv"

# Valoración Buffett (DCF de flujo de caja libre)
BUFFETT_CRECIMIENTO = 0.05        # crecimiento anual del FCF durante la proyección
BUFFETT_ANOS_PROYECCION = 10
BUFFETT_ANOS_FCF_MEDIO = 3        # años (como máximo) promediados para normalizar el FCF base
BUFFETT_TASA_DESCUENTO = 0.10
BUFFETT_CRECIMIENTO_TERMINAL = 0.025  # crecimiento perpetuo tras la proyección (< tasa de descuento)

# Régimen de mercado
MERCADO_ALERTA_VT_RSI_SEMANAL = 78
MERCADO_ALERTA_VOLATILIDAD = 35
MERCADO_ALERTA_DIST_MA200_PCT = 20
