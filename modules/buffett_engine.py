# ============================================================================
#  NUEVO MÓDULO R-I-C-O — MOTOR VALOR INTRÍNSECO (FILOSOFÍA WARREN BUFFETT)
# ============================================================================

import yfinance as yf
import numpy as np
import pandas as pd
import logging
from typing import Dict, Any, Optional, List

from modules.config import (
    BUFFETT_CRECIMIENTO, BUFFETT_ANOS_PROYECCION,
    BUFFETT_TASA_DESCUENTO, BUFFETT_CRECIMIENTO_TERMINAL
)

logger = logging.getLogger(__name__)

class _MetricaFaltante(Exception):
    def __init__(self, nombre: str, df: pd.DataFrame):
        super().__init__(nombre)
        self.nombre = nombre
        self.df = df


def _norm(nombre: Any) -> str:
    return str(nombre).lower().replace(' ', '').replace('-', '').replace('_', '')


def _fila(df: pd.DataFrame, *nombres: str) -> Optional[pd.Series]:
    """Busca una fila por nombre normalizado, probando los nombres en orden."""
    indice = {}
    for original in df.index:
        indice.setdefault(_norm(original), original)
    for nombre in nombres:
        clave = indice.get(_norm(nombre))
        if clave is not None:
            fila = df.loc[clave]
            if isinstance(fila, pd.DataFrame):  # índice duplicado
                fila = fila.iloc[0]
            return fila
    return None


def _ultimo(serie: Optional[pd.Series]) -> Optional[float]:
    """Primer valor no-NaN en el orden de columnas (más reciente primero)."""
    if serie is None:
        return None
    validos = serie.dropna()
    return validos.iloc[0] if len(validos) else None


def _requerida(df: pd.DataFrame, *nombres: str) -> float:
    valor = _ultimo(_fila(df, *nombres))
    if valor is None:
        raise _MetricaFaltante(nombres[0], df)
    return valor


def analizar_filosofia_buffett(simbolo: str) -> Optional[Dict[str, Any]]:
    """
    Escanea un activo bajo los criterios cuantitativos rigurosos de Warren Buffett.
    Evita la lectura directa de la SEC usando los estados financieros consolidados de yfinance.
    """
    try:
        ticker = yf.Ticker(simbolo)
        
        # 1. Cargar Estados Financieros Históricos (Últimos 3-4 años)
        financials = ticker.financials
        balance_sheet = ticker.balance_sheet
        cashflow = ticker.cashflow
        
        if financials.empty or balance_sheet.empty or cashflow.empty:
            logger.warning(f"Filtro Buffett: {simbolo} no tiene estados financieros suficientes.")
            return None
            
        # Extraer variables clave del último año con manejo robusto de nombres de filas
        try:
            # Soporte para variaciones de nombres en el índice de yfinance
            revenue = _requerida(financials, 'Total Revenue', 'Operating Revenue')
            net_income = _requerida(financials, 'Net Income', 'Net Income Common Stockholders')
            operating_income = _requerida(financials, 'Operating Income')
            gross_profit = _requerida(financials, 'Gross Profit')

            equity = _requerida(balance_sheet, 'Stockholders Equity', 'Common Stock Equity',
                                'Total Equity Gross Minority Interest')
            # 'Total Debt' ya incluye largo plazo y papel comercial: sumarlos lo contaba dos veces
            def _bs(*keys: str) -> float:
                v = _ultimo(_fila(balance_sheet, *keys))
                return 0.0 if v is None else float(v)

            deuda_total = _ultimo(_fila(balance_sheet, 'Total Debt'))
            if deuda_total is not None:
                total_debt = float(deuda_total)
            else:
                total_debt = _bs('Long Term Debt') + _bs('Current Debt') + _bs('Commercial Paper')
            caja = _bs('Cash Cash Equivalents And Short Term Investments') or _bs('Cash And Cash Equivalents')

            free_cash_flow = _ultimo(_fila(cashflow, 'Free Cash Flow'))
            if free_cash_flow is None:
                # Proxy alternativo de Owner Earnings si no viene la fila explícita
                operating_cash = _requerida(cashflow, 'Operating Cash Flow',
                                            'Cash Flow From Continuing Operating Activities')
                capex_v = _ultimo(_fila(cashflow, 'Capital Expenditure'))
                capex = abs(capex_v) if capex_v is not None else 0.0
                free_cash_flow = operating_cash - capex

        except _MetricaFaltante as mf:
            filas = [str(i) for i in mf.df.index[:8]]
            logger.warning(f"Filtro Buffett: {simbolo} carece de la métrica contable esencial "
                           f"'{mf.nombre}'. Filas disponibles: {filas}. Saltando.")
            return None

        # 2. CALCULAR LOS RATIOS FINANCIEROS DE BUFFETT
        # Margen Bruto (Ventaja de manufactura/precios)
        margen_bruto = round((gross_profit / revenue) * 100, 2)
        # Margen Operativo (Eficiencia interna y Moat comercial)
        margen_operativo = round((operating_income / revenue) * 100, 2)
        # Retorno sobre Capital Propio (ROE)
        roe = round((net_income / equity) * 100, 2) if equity > 0 else 0.0
        # Años necesarios para pagar la deuda con la utilidad neta actual
        anos_pago_deuda = round(total_debt / net_income, 2) if net_income > 0 else 999.0

        # Historial de estabilidad: Verificar que las ganancias netas no sean erráticas
        serie_ni = _fila(financials, 'Net Income', 'Net Income Common Stockholders')
        historico_net_income = serie_ni.dropna().values
        ganancias_estables = all(x > 0 for x in historico_net_income)

        # 3. EVALUACIÓN PASA/NO PASA (Puntuación Cuantitativa de Moat)
        puntos_score = 0
        if margen_bruto >= 40.0: puntos_score += 25
        if margen_operativo >= 15.0: puntos_score += 25
        if roe >= 15.0: puntos_score += 25
        if anos_pago_deuda <= 3.5: puntos_score += 25
        if not ganancias_estables: puntos_score -= 30  # Castigo por pérdidas recientes

        # 4. VALORACIÓN: CÁLCULO DEL VALOR INTRÍNSECO (Flujo de Caja Capitalizado Conservador)
        # Usamos un modelo de crecimiento de cupones modificado de Buffett (tasa de descuento del 10%)
        precio_actual = ticker.history(period="1d")["Close"].iloc[-1]
        info = ticker.info
        shares_outstanding = info.get('sharesOutstanding')
        
        if not shares_outstanding or free_cash_flow <= 0:
            return None
            
        # DCF en dos etapas: N años creciendo a tasa_crecimiento + valor terminal
        # (Gordon) creciendo a perpetuidad a g_terminal; todo descontado a tasa_descuento.
        # Sin valor terminal se ignoraba todo el flujo posterior al año 10 y el valor
        # intrínseco salía en torno a la mitad del real.
        tasa_crecimiento = BUFFETT_CRECIMIENTO
        tasa_descuento = BUFFETT_TASA_DESCUENTO
        g_terminal = BUFFETT_CRECIMIENTO_TERMINAL
        valor_presente_fcf = 0.0
        fcf_proyectado = free_cash_flow

        for anio in range(1, BUFFETT_ANOS_PROYECCION + 1):
            fcf_proyectado *= (1 + tasa_crecimiento)
            valor_presente_fcf += fcf_proyectado / ((1 + tasa_descuento) ** anio)

        valor_terminal = fcf_proyectado * (1 + g_terminal) / (tasa_descuento - g_terminal)
        vp_terminal = valor_terminal / ((1 + tasa_descuento) ** BUFFETT_ANOS_PROYECCION)

        # El FCF pertenece a toda la empresa: para llegar al valor del accionista
        # se resta la deuda y se suma la caja.
        valor_intrinseco_empresa = valor_presente_fcf + vp_terminal - total_debt + caja
        valor_intrinseco_accion = round(valor_intrinseco_empresa / shares_outstanding, 2)
        
        # Calcular Margen de Seguridad Real (%)
        if valor_intrinseco_accion > 0:
            margen_seguridad = round(((valor_intrinseco_accion - precio_actual) / valor_intrinseco_accion) * 100, 2)
        else:
            margen_seguridad = -999.0

        # Determinación de Oportunidad Exitosa
        # Puntuación cuantitativa excelente (>75) y cotizando con al menos 20% de descuento
        es_oportunidad_buffett = puntos_score >= 75 and margen_seguridad >= 20.0
        
        if es_oportunidad_buffett:
            senal = "COMPRAR OPORTUNIDAD"
            razon = f"Moat Score {puntos_score}/100 | Descuento del {margen_seguridad}% vs Valor Intrínseco."
        elif puntos_score >= 75:
            senal = "VALOR EXCELENTE / PRECIO ALTO"
            razon = f"Empresa magnífica, pero cara. Margen de seguridad insuficiente ({margen_seguridad}%)."
        else:
            senal = "DESCARTADO"
            razon = f"No cumple criterios de negocio Buffett (Score: {puntos_score}/100)."

        return {
            "simbolo": simbolo,
            "tipo": "ACCION_POTENCIAL",
            "precio_actual": round(precio_actual, 2),
            "valor_intrinseco": valor_intrinseco_accion,
            "margen_bruto": margen_bruto,
            "margen_operativo": margen_operativo,
            "roe": roe,
            "anos_deuda": anos_pago_deuda,
            "score_buffett": puntos_score,
            "margen_seguridad": margen_seguridad,
            "senal": senal,
            "razon": razon
        }
        
    except Exception as e:
        logger.error(f"Error procesando análisis Buffett para {simbolo}: {e}")
        return None
