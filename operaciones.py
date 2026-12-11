#!/usr/bin/env python3
# ============================================================================
#  REGISTRO DE OPERACIONES REALES (compras / ventas del usuario)
#
#  Uso:
#    ./operaciones.py compra TICKER MONTO_CLP [--precio P] [--usd-clp X] [--fecha YYYY-MM-DD] [--nota TXT]
#    ./operaciones.py venta  TICKER (MONTO_CLP | --todo) [--precio P] [--usd-clp X] ...
#    ./operaciones.py listar
# ============================================================================

import argparse
import logging
import sys
from datetime import datetime

from modules import config, state

logging.basicConfig(level=logging.WARNING, format="%(levelname)s: %(message)s")
logger = logging.getLogger(__name__)


def _precio_yfinance(ticker: str) -> float:
    import yfinance as yf  # import local: `listar` funciona sin yfinance
    datos = yf.Ticker(ticker).history(period="5d")
    if datos is None or len(datos) == 0:
        raise RuntimeError(f"sin datos de precio para {ticker}")
    return float(datos["Close"].dropna().iloc[-1])


def _usd_clp_yfinance() -> float:
    from modules.technical import obtener_usd_clp  # import local
    return float(obtener_usd_clp())


def _completar(args) -> tuple:
    """Devuelve (precio, usd_clp), consultando yfinance lo que falte."""
    precio = args.precio
    usd_clp = args.usd_clp
    if precio is None:
        precio = _precio_yfinance(args.ticker)
    if usd_clp is None:
        usd_clp = _usd_clp_yfinance()
    if not precio or precio <= 0 or not usd_clp or usd_clp <= 0:
        raise RuntimeError("precio o usd_clp inválido")
    return precio, usd_clp


def _confirmar(args) -> bool:
    if args.si or not sys.stdin.isatty():
        return True
    return input("¿Registrar? [s/N]: ").strip().lower() in ("s", "si", "sí", "y")


def _registrar(args, tipo: str, monto_clp: float, precio: float, usd_clp: float) -> int:
    fecha = args.fecha or datetime.now().strftime("%Y-%m-%d")
    unidades = monto_clp / usd_clp / precio
    print("Se va a registrar:")
    print(f"  fecha={fecha} ticker={args.ticker} tipo={tipo}")
    print(f"  monto={monto_clp:,.0f} CLP  precio={precio:.4f}  usd_clp={usd_clp:.2f}  "
          f"unidades={unidades:.6f}  nota={args.nota!r}")
    if not _confirmar(args):
        print("Cancelado.")
        return 1
    state.registrar_operacion(config.CSV_OPERACIONES, fecha, args.ticker, tipo,
                              monto_clp, precio, usd_clp, args.nota)
    print(f"Operación registrada en {config.CSV_OPERACIONES}")
    return 0


def cmd_compra(args) -> int:
    if args.monto_clp <= 0:
        print("El monto debe ser > 0", file=sys.stderr)
        return 2
    precio, usd_clp = _completar(args)
    return _registrar(args, "COMPRA", args.monto_clp, precio, usd_clp)


def cmd_venta(args) -> int:
    if args.todo == (args.monto_clp is not None):
        print("Indique MONTO_CLP o --todo (uno solo)", file=sys.stderr)
        return 2
    precio, usd_clp = _completar(args)
    if args.todo:
        pos = state.posiciones_desde_operaciones(
            state.cargar_operaciones(config.CSV_OPERACIONES)).get(args.ticker)
        if not pos:
            print(f"No hay posición abierta de {args.ticker}", file=sys.stderr)
            return 2
        monto = pos["unidades"] * precio * usd_clp
    else:
        monto = args.monto_clp
    if monto <= 0:
        print("El monto debe ser > 0", file=sys.stderr)
        return 2
    return _registrar(args, "VENTA", monto, precio, usd_clp)


def cmd_listar(args) -> int:
    ops = state.cargar_operaciones(config.CSV_OPERACIONES)
    if not ops:
        print(f"Registro vacío ({config.CSV_OPERACIONES}): aún no hay operaciones reales.")
        return 0
    pos = state.posiciones_desde_operaciones(ops)
    if not pos:
        print("Sin posiciones abiertas.")
        return 0
    print(f"{'Ticker':<10}{'Unidades':>14}{'Costo medio':>14}{'Invertido USD':>16}  Fecha")
    for t in sorted(pos):
        p = pos[t]
        print(f"{t:<10}{p['unidades']:>14.6f}{p['precio_compra']:>14.4f}"
              f"{p['invertido_usd']:>16.2f}  {p['fecha_compra']}")
    return 0


def _comunes(p):
    p.add_argument("--precio", type=float, help="precio por unidad (por defecto: último cierre yfinance)")
    p.add_argument("--usd-clp", type=float, dest="usd_clp", help="tipo de cambio USD/CLP")
    p.add_argument("--fecha", help="YYYY-MM-DD (por defecto: hoy)")
    p.add_argument("--nota", default="", help="nota libre")
    p.add_argument("--si", action="store_true", help="no pedir confirmación")


def main() -> int:
    parser = argparse.ArgumentParser(description="Registro de operaciones reales")
    sub = parser.add_subparsers(dest="cmd", required=True)

    pc = sub.add_parser("compra", help="registrar una compra")
    pc.add_argument("ticker")
    pc.add_argument("monto_clp", type=float)
    _comunes(pc)
    pc.set_defaults(func=cmd_compra)

    pv = sub.add_parser("venta", help="registrar una venta")
    pv.add_argument("ticker")
    pv.add_argument("monto_clp", type=float, nargs="?", default=None)
    pv.add_argument("--todo", action="store_true", help="vender toda la posición")
    _comunes(pv)
    pv.set_defaults(func=cmd_venta)

    pl = sub.add_parser("listar", help="mostrar posiciones reales")
    pl.set_defaults(func=cmd_listar)

    args = parser.parse_args()
    if getattr(args, "fecha", None):
        try:
            datetime.strptime(args.fecha, "%Y-%m-%d")
        except ValueError:
            parser.error("--fecha debe ser YYYY-MM-DD")
    try:
        return args.func(args)
    except (RuntimeError, ValueError) as e:
        print(f"Error: {e}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
