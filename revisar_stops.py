#!/usr/bin/env python3
# ============================================================================
#  R-I-C-O — Revisión diaria de stops (solo lectura)
#  Vigila las posiciones abiertas en ACCIONES y avisa por correo solo si hay
#  trailing stop o alerta de venta. No escribe en CSV, BD ni operaciones.csv.
# ============================================================================

import os
import sys
import logging
from datetime import datetime, timezone

logging.basicConfig(
    level=logging.INFO,
    stream=sys.stderr,
    format="%(asctime)s [%(levelname)s] %(message)s",
)
logger = logging.getLogger("revisar_stops")

ETFS_CONOCIDOS = {"ITOT", "BND", "VT"}
ARCHIVO_PRUEBA = "alerta_stops_prueba.html"


def construir_html(alertas, fecha):
    """HTML simple con una fila por alerta."""
    from modules import config
    filas = ""
    for a in alertas:
        filas += (
            "<tr>"
            f"<td>{a['ticker']}</td>"
            f"<td>${a['precio']:,.2f}</td>"
            f"<td>{a['caida']:.2f}%</td>"
            f"<td>{a['umbral']:.1f}%</td>"
            f"<td>{a['accion']}</td>"
            "</tr>"
        )
    return (
        "<html><body style='font-family:Arial,sans-serif'>"
        "<h2>R-I-C-O — Alerta de stops</h2>"
        f"<p>{fecha}</p>"
        "<table border='1' cellpadding='6' cellspacing='0' style='border-collapse:collapse'>"
        "<tr><th>Ticker</th><th>Precio</th><th>Caída desde máximo</th>"
        "<th>Umbral</th><th>Acción sugerida</th></tr>"
        f"{filas}</table>"
        "<p>Si vendes, regístralo con: <code>python operaciones.py venta TICKER --todo</code></p>"
        "</body></html>"
    )


def _publicar_stops(revisadas, alertas) -> None:
    """Publica datos/stops.json; un fallo se registra pero no afecta al resto."""
    try:
        from modules import exportar
        exportar.escribir_stops("datos/stops.json", revisadas, alertas)
    except Exception as e:
        logger.error("Error exportando datos/stops.json: %s", e)


def main() -> int:
    from modules import config, state, technical, html_generator

    dry_run = os.environ.get("RICO_DRY_RUN") == "1"
    fecha = datetime.now(timezone.utc).strftime("%Y-%m-%d %H:%M UTC")
    logger.info("Revisión de stops — %s", fecha)

    compras = state.get_historico_compras(
        {}, csv_path=config.CSV_HISTORICO, operaciones_path=config.CSV_OPERACIONES
    )
    excluidos = set(config.ETFS_CORE) | ETFS_CONOCIDOS
    posiciones = {t: d for t, d in compras.items() if t not in excluidos}

    if not posiciones:
        logger.info("Sin posiciones abiertas en acciones. Nada que revisar.")
        _publicar_stops([], [])
        return 0

    alertas = []
    revisadas = []
    alertas_pub = []
    analizadas = 0
    for ticker in sorted(posiciones):
        try:
            r = technical.analizar_accion(ticker, posiciones)
        except Exception as e:
            logger.error("Error analizando %s: %s", ticker, e)
            r = None
        if not r:
            logger.warning("%s: sin análisis disponible", ticker)
            continue
        analizadas += 1
        caida = r.get("caida_desde_compra") or 0.0
        precio = r.get("precio") or 0.0
        print(f"{ticker:8s} precio={precio:>10.2f}  caída desde máximo={caida:>6.2f}%  señal={r.get('senal')}")

        revisadas.append({
            "simbolo": ticker,
            "precio": r.get("precio"),
            "caida_desde_compra": r.get("caida_desde_compra"),
            "senal": r.get("senal"),
        })
        venta = r.get("alerta_venta")
        if r.get("trailing_stop"):
            alertas_pub.append({
                "simbolo": ticker, "tipo": "TRAILING STOP",
                "detalle": f"Caída {caida}% desde el máximo posterior a la compra",
            })
        if venta:
            alertas_pub.append({
                "simbolo": ticker, "tipo": "VENTA", "detalle": venta.get("etiqueta") or "",
            })
        if r.get("trailing_stop") or venta:
            if venta:
                accion = venta.get("etiqueta") or "Revisar/cerrar posición (trailing stop)"
            else:
                accion = "Revisar/cerrar posición (trailing stop)"
            alertas.append({
                "ticker": ticker,
                "precio": precio,
                "caida": caida,
                "umbral": config.ACCION_TRAILING_STOP_PCT,
                "accion": accion,
            })

    if analizadas == 0:
        logger.error("No se pudo analizar ninguna posición.")
        return 1

    _publicar_stops(revisadas, alertas_pub)

    if not alertas:
        logger.info("Sin alertas de stops. No se envía correo.")
        return 0

    logger.info("Alertas: %s", ", ".join(a["ticker"] for a in alertas))
    html = construir_html(alertas, fecha)

    if dry_run:
        with open(ARCHIVO_PRUEBA, "w", encoding="utf-8") as f:
            f.write(html)
        logger.info("MODO PRUEBA: correo no enviado, HTML guardado en %s", ARCHIVO_PRUEBA)
        return 0

    settings = config.load_settings()
    asunto = f"Alerta stops {datetime.now(timezone.utc).strftime('%Y-%m-%d')} UTC"
    if not html_generator.enviar_correo(html, asunto, settings):
        logger.error("Falló el envío del correo de alerta.")
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
