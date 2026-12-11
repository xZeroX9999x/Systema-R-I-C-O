#!/usr/bin/env python3
# ============================================================================
#  BUSCADOR R-I-C-O — analiza cualquier acción/ETF de Yahoo Finance con las
#  reglas del bot. Solo terminal: no envía correo ni escribe en BD/CSV.
# ============================================================================

import argparse
import logging
import sys

from modules import buscador

logging.basicConfig(level=logging.WARNING, stream=sys.stderr)
logging.getLogger("yfinance").setLevel(logging.CRITICAL)


def elegir_candidato(consulta, candidatos, interactivo):
    """Devuelve el candidato elegido o None si se omite / no hay resultados."""
    if not candidatos:
        print(f"No encontré '{consulta}' en Yahoo Finance")
        return None

    primero = candidatos[0]
    if len(candidatos) == 1 or primero["simbolo"].lower() == consulta.strip().lower():
        return primero

    if not interactivo:
        print(f"'{consulta}': elijo el primer resultado ({primero['simbolo']} — {primero['nombre']})")
        return primero

    print(f"Resultados para '{consulta}':")
    for i, c in enumerate(candidatos, 1):
        print(f"  {i}) {c['simbolo']} — {c['nombre']} [{c['tipo']}] {c['bolsa']}")
    while True:
        try:
            resp = input("Elige un número (Enter = 1, 0 = omitir): ").strip()
        except EOFError:
            return None
        if resp == "":
            return primero
        if resp.isdigit():
            n = int(resp)
            if n == 0:
                return None
            if 1 <= n <= len(candidatos):
                return candidatos[n - 1]
        print("Entrada inválida.")


def analizar_consulta(consulta, interactivo, incluir_buffett):
    candidatos = buscador.resolver_consulta(consulta)
    elegido = elegir_candidato(consulta, candidatos, interactivo)
    if not elegido:
        return None
    print(f"Analizando {elegido['simbolo']}...")
    return buscador.analizar(elegido["simbolo"], elegido["tipo"],
                             elegido["nombre"], incluir_buffett)


def main():
    parser = argparse.ArgumentParser(
        description="Analiza cualquier acción/ETF de Yahoo Finance con las reglas del bot R-I-C-O.")
    parser.add_argument("consultas", nargs="*", help="Tickers o nombres a analizar")
    parser.add_argument("--sin-buffett", action="store_true", help="Omitir el análisis Buffett")
    parser.add_argument("--primero", action="store_true",
                        help="Elegir siempre el primer candidato sin preguntar")
    args = parser.parse_args()

    incluir_buffett = not args.sin_buffett
    interactivo = sys.stdin.isatty() and not args.primero

    if not args.consultas:
        try:
            while True:
                consulta = input("Ticker o nombre (Enter o 'salir' para terminar): ").strip()
                if consulta == "" or consulta.lower() == "salir":
                    break
                res = analizar_consulta(consulta, not args.primero, incluir_buffett)
                if res:
                    print(buscador.formatear_reporte(res))
                    print()
        except (EOFError, KeyboardInterrupt):
            print()
        return 0

    resultados = []
    for consulta in args.consultas:
        res = analizar_consulta(consulta, interactivo, incluir_buffett)
        if res:
            print(buscador.formatear_reporte(res))
            print()
            resultados.append(res)
    if len(resultados) > 1:
        print(buscador.formatear_tabla(resultados))
    return 0


if __name__ == "__main__":
    sys.exit(main())
