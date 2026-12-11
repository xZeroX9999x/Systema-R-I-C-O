# ============================================================================
#  MÓDULO 6 — CONTEXTO CUALITATIVO (LLM)
#  Noticias reales de Yahoo Finance + endpoint compatible con OpenAI Chat
#  Completions. Si algo falla, no se inventa nada: se omite el ticker.
# ============================================================================

import os
import json
import logging
import requests
import yfinance as yf
from typing import Dict, List, Any

logger = logging.getLogger(__name__)

MAX_NOTICIAS = 3
TIMEOUT_LLM = 30


def obtener_contexto_llm(acciones: List[Dict],
                         api_key: str,
                         modelo: str = "Qwen3.7-Max") -> Dict[str, Any]:
    """
    Obtiene contexto cualitativo real para las acciones usando un LLM.

    Devuelve {} si falta LLM_API_KEY o LLM_BASE_URL. Los tickers que fallen
    simplemente no aparecen en el resultado.
    """
    base_url = os.environ.get("LLM_BASE_URL", "").strip()
    if not api_key or not base_url:
        logger.info("LLM_API_KEY o LLM_BASE_URL no configurados. Sin contexto cualitativo.")
        return {}

    contexto: Dict[str, Any] = {}
    for acc in acciones or []:
        ticker = acc.get('simbolo')
        if not ticker:
            continue
        noticias = obtener_noticias_reales(ticker)
        try:
            resultado = generar_contexto_llm(
                ticker, acc.get('senal', ''), acc.get('rsi', ''),
                noticias, api_key, modelo, base_url
            )
        except Exception as e:
            logger.error(f"Error generando contexto LLM para {ticker}: {e}")
            continue
        if resultado:
            contexto[ticker] = resultado
    return contexto


def obtener_noticias_reales(ticker: str) -> List[str]:
    """Titulares reales de yfinance (máx. 3). Lista vacía si no hay o falla."""
    try:
        items = yf.Ticker(ticker).news or []
    except Exception as e:
        logger.warning(f"No se pudieron obtener noticias de {ticker}: {e}")
        return []

    titulares: List[str] = []
    for item in items:
        if not isinstance(item, dict):
            continue
        titulo = item.get("title")
        if not titulo and isinstance(item.get("content"), dict):
            titulo = item["content"].get("title")
        if titulo:
            titulares.append(str(titulo).strip())
        if len(titulares) >= MAX_NOTICIAS:
            break
    return titulares


def _parsear_respuesta(texto: str) -> Dict[str, Any]:
    """Parsea la respuesta del LLM con tolerancia a texto no JSON."""
    limpio = (texto or "").strip()
    if limpio.startswith("```"):
        limpio = limpio.strip("`")
        if limpio.lower().startswith("json"):
            limpio = limpio[4:]
        limpio = limpio.strip()
    try:
        datos = json.loads(limpio)
        if isinstance(datos, dict):
            confianza = str(datos.get("confianza", "BAJA")).upper()
            if confianza not in ("ALTA", "MEDIA", "BAJA"):
                confianza = "BAJA"
            return {
                "contexto": str(datos.get("contexto", "")).strip(),
                "riesgo_clave": str(datos.get("riesgo_clave", "")).strip(),
                "confianza": confianza,
            }
    except (ValueError, TypeError):
        pass
    return {"contexto": (texto or "").strip(), "riesgo_clave": "", "confianza": "BAJA"}


def generar_contexto_llm(ticker: str, senal: str, rsi: Any, noticias: List[str],
                         api_key: str, modelo: str, base_url: str) -> Dict[str, Any]:
    """
    Llama a POST {base_url}/chat/completions. Devuelve {} ante cualquier
    error de red/HTTP o respuesta vacía.
    """
    titulares = "; ".join(noticias[:MAX_NOTICIAS]) if noticias else "(sin titulares disponibles)"
    prompt = (
        f"Activo: {ticker}. Señal técnica: {senal}. RSI: {rsi}.\n"
        f"Titulares recientes: {titulares}\n"
        "Responde SOLO con un JSON con las claves: "
        "\"contexto\" (1 línea), \"riesgo_clave\" (1 línea), "
        "\"confianza\" (ALTA, MEDIA o BAJA). "
        "No inventes datos. Si no hay información relevante, "
        "contexto = \"Sin catalizadores recientes\"."
    )
    url = f"{base_url.rstrip('/')}/chat/completions"
    try:
        resp = requests.post(
            url,
            headers={"Authorization": f"Bearer {api_key}", "Content-Type": "application/json"},
            json={
                "model": modelo,
                "messages": [
                    {"role": "system", "content": "Eres un analista financiero conciso. Respondes en español."},
                    {"role": "user", "content": prompt},
                ],
                "temperature": 0.2,
            },
            timeout=TIMEOUT_LLM,
        )
        resp.raise_for_status()
        texto = resp.json()["choices"][0]["message"]["content"]
    except Exception as e:
        logger.error(f"Error en llamada a LLM para {ticker}: {e}")
        return {}

    if not texto or not str(texto).strip():
        return {}
    return _parsear_respuesta(str(texto))
