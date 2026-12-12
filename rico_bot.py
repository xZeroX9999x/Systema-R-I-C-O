#!/usr/bin/env python3
# ============================================================================
#  SISTEMA R-I-C-O v5.0 — CRECIMIENTO DE LARGO PLAZO + TÁCTICO
#
#  FILOSOFÍA:
#  - ETFs diversificados = buy-and-hold con DCA mensual fijo + rebalanceo
#  - Acciones individuales = señales tácticas de RSI/momentum + gestión de riesgo
#  - Escáner Buffett = Análisis de valor intrínseco y Moat económico en Watchlist
# ============================================================================

import os
import sys
import logging
from datetime import datetime, timezone
from modules import (
    config,
    state,
    technical,
    backtest,
    allocation,
    context,
    decision,
    exportar,
    html_generator,
    benchmark
)

# Configurar logging
config.setup_logging()
logger = logging.getLogger(__name__)

def main():
    """Flujo principal del sistema R-I-C-O Bot v5.0"""
    logger.info("=" * 60)
    logger.info(f"R-I-C-O Bot v5.0 — {datetime.now(timezone.utc).strftime('%Y-%m-%d %H:%M:%S UTC')}")
    logger.info("=" * 60)

    dry_run = os.environ.get("RICO_DRY_RUN") == "1"
    if dry_run:
        logger.info("MODO PRUEBA activo: sin correo ni registro de operaciones.")

    # 1. Configuración inicial
    logger.info("Cargando configuración...")
    settings = config.load_settings()
    
    # 2. Gestionar estado (posiciones y transacciones)
    logger.info("Cargando estado transaccional...")
    try:
        db_conn = state.get_db_connection()
        state.init_db(db_conn)
        posiciones = state.load_positions(db_conn)
    except Exception as e:
        logger.error(f"Error al cargar estado transaccional: {e}")
        posiciones = {}
        db_conn = None
    historico_compras = state.get_historico_compras(posiciones, config.CSV_HISTORICO, config.CSV_OPERACIONES)
    compra_mes = state.fecha_compra_del_mes(config.CSV_HISTORICO)
    logger.info(f"Posiciones conocidas: {sorted(historico_compras) or 'ninguna'}")
    if compra_mes:
        logger.info(f"Compra del mes ya registrada el {compra_mes}: reporte solo de seguimiento.")

    # 3. Obtener datos de mercado
    logger.info("Obteniendo datos de mercado...")
    usd_clp = technical.obtener_usd_clp()
    logger.info(f"USD/CLP: ${usd_clp:,.0f}")
    
    # 4. Análisis técnico con precios ajustados
    logger.info("Ejecutando análisis técnico...")
    resultados_etfs = []
    resultados_acciones = []
    
    for simbolo in config.ETFS_CORE:
        logger.info(f"ETF {simbolo}...")
        r = technical.analizar_etf(simbolo)
        if r:
            resultados_etfs.append(r)
            logger.info(f"  Mom 6m:{r['momentum_6m']}% | Score:{r['score']} | {r['senal']}")
    
    for simbolo in config.ACCIONES_TACTICAS:
        logger.info(f"ACC {simbolo}...")
        r = technical.analizar_accion(simbolo, historico_compras)
        if r:
            resultados_acciones.append(r)
            logger.info(f"  RSI:{r['rsi']} | Score:{r['score']} | {r['senal']}")
            
    # 4b. Escáner de Oportunidades de Alta Ganancia (Filosofía Warren Buffett)
    logger.info("Ejecutando escáner de valor Buffett en Watchlist de Vigilancia...")
    from modules import buffett_engine
    
    oportunidades_encontradas = []
    buffett_todos = []
    for simbolo in config.ACCIONES_VIGILANCIA_BUFFETT:
        logger.info(f"Escaneando métricas Buffett para {simbolo}...")
        res_buffett = buffett_engine.analizar_filosofia_buffett(simbolo)
        if res_buffett:
            buffett_todos.append(res_buffett)
            logger.info(
                f"Buffett: {simbolo} puntos {res_buffett.get('score_buffett')} | "
                f"margen seg. {res_buffett.get('margen_seguridad')}% | precio/valor {res_buffett.get('precio_sobre_valor')} | "
                f"valor {res_buffett.get('valor_intrinseco')} | señal {res_buffett.get('senal')}")
        if res_buffett and res_buffett["senal"] == "COMPRAR OPORTUNIDAD":
            oportunidades_encontradas.append(res_buffett)
            logger.info(f"  🔥 ¡OPORTUNIDAD DETECTADA!: {res_buffett['razon']}")
    
    if not resultados_etfs + resultados_acciones:
        logger.error("No se pudo analizar ningún activo del portafolio base. Abortando.")
        if db_conn:
            db_conn.close()
        return 1

    # 5. Backtesting para validación de señales
    logger.info("Validando señales con backtesting...")
    backtest_results = backtest.validar_senales(
        resultados_etfs, 
        resultados_acciones,
        settings['COMISION']
    )
    logger.info(f"Backtest: Sharpe {backtest_results['sharpe']:.2f} | Max DD {backtest_results['max_drawdown']:.1%}")
    comp = backtest_results.get('comparacion') or {}
    if comp:
        nombres = ("actual", "atr", "e1_retroceso", "e2_fuerza", "e3_retroceso_fuerza",
                   "s1_tendencia", "buy_hold")
        for nombre in nombres:
            m = comp.get(nombre)
            if m:
                logger.info(
                    f"Backtest: [{nombre}] ret {m['total_return']:.1%} | Sharpe {m['sharpe']:.2f} | "
                    f"DD {m['max_drawdown']:.1%} | PF {m['profit_factor']:.2f} | "
                    f"ops {m['operaciones']:.0f} | expo {m['exposicion']:.0%}")
        oos = comp.get('fuera_de_muestra') or {}
        if oos:
            logger.info(
                "Backtest: [último año] "
                + " / ".join(f"{nombre} {oos[nombre]['total_return']:.1%}"
                             for nombre in nombres if oos.get(nombre)))
        # Robustez por acción: actual vs s1_tendencia vs buy_hold (5 años y último año)
        det_oos = comp.get('detalle_ultimo_anio') or {}
        for ticker, est in (comp.get('detalle') or {}).items():
            partes = []
            for nombre in ("actual", "s1_tendencia", "buy_hold"):
                m = est.get(nombre)
                u = det_oos.get(ticker, {}).get(nombre)
                if m:
                    partes.append(
                        f"{nombre} ret {m['total_return']:.1%} DD {m['max_drawdown']:.1%} "
                        f"PF {m['profit_factor']:.2f} ops {m['operaciones']:.0f}"
                        + (f" (1a {u['total_return']:.1%})" if u else ""))
            logger.info(f"Detalle backtest: {ticker}: " + " | ".join(partes))

    # 6. Asignación por volatilidad targeting y motor de decisión
    logger.info("Calculando asignación por volatilidad...")
    # Precios actuales: los analizados + posiciones no analizadas (p. ej. ITOT)
    precios = {r['simbolo']: r['precio'] for r in resultados_etfs + resultados_acciones if r}
    faltantes = [t for t in historico_compras if t not in precios]
    if faltantes:
        precios.update(technical.obtener_precios_actuales(faltantes))
    decision_input = {
        'resultados_etfs': resultados_etfs,
        'resultados_acciones': resultados_acciones,
        'posiciones': historico_compras,
        'historico_compras': historico_compras,
        'precios': precios,
        'saldo_reserva': state.saldo_reserva(config.CSV_HISTORICO),
        'usd_clp': usd_clp,
        'settings': settings,
        'compra_mes_registrada': compra_mes
    }
    decision_result = decision.ejecutar_motor(decision_input)

    # Benchmark: ¿la estrategia supera a comprar solo VT?
    comparacion_vt = benchmark.comparar_con_vt(
        historico_compras, precios, config.CSV_HISTORICO, config.CSV_OPERACIONES
    )
    
    # Inyección segura de oportunidades Buffett para el ecosistema global de datos
    decision_result['oportunidades_buffett'] = oportunidades_encontradas

    # 7. Contexto cualitativo (LLM)
    logger.info("Obteniendo contexto cualitativo...")
    contexto_llm = context.obtener_contexto_llm(
        decision_result['acciones'],
        settings['LLM_API_KEY'],
        settings['LLM_MODEL']
    )

    # 8. Generar reporte HTML
    logger.info("Generando reporte HTML...")
    fecha_hora = datetime.now(timezone.utc).strftime('%Y-%m-%d %H:%M:%S UTC')
    html = html_generator.generar_html(
        decision_result['resultados'],
        decision_result,
        usd_clp,
        fecha_hora,
        backtest_results,
        contexto_llm,
        comparacion_vt
    )

    # 9a. Publicar datos para la app (antes del correo; un fallo no impide el correo)
    export_ok = True
    try:
        exportar.escribir_estado(
            "datos/estado.json",
            usd_clp=usd_clp,
            decision=decision_result,
            resultados=decision_result.get('resultados') or (resultados_etfs + resultados_acciones),
            buffett=buffett_todos,
            backtest=backtest_results,
            comparacion_vt=comparacion_vt,
            posiciones=historico_compras,
        )
    except Exception as e:
        logger.error(f"Error exportando datos/estado.json: {e}")
        export_ok = False

    # 9. Enviar correo y registrar transacciones (o modo prueba)
    if dry_run:
        with open("reporte_prueba.html", "w", encoding="utf-8") as f:
            f.write(html)
        etf = decision_result.get('etf', {})
        print("=== MODO PRUEBA (RICO_DRY_RUN=1) ===")
        print(f"ETF elegido: {etf.get('simbolo')} ({etf.get('monto', 0):,} CLP)")
        for acc in decision_result.get('acciones', []):
            print(f"Acción: {acc.get('simbolo')} ({acc.get('monto', 0):,} CLP)")
        print(f"Régimen: {decision_result.get('regimen', {}).get('estado')}")
        alertas = [f"VENTA {a.get('simbolo')}" for a in decision_result.get('alertas_venta', [])]
        alertas += [f"TRAILING STOP {t.get('simbolo')}" for t in decision_result.get('trailing_stops', [])]
        print(f"Alertas: {', '.join(alertas) or 'ninguna'}")
        print(f"Benchmark vs VT: {comparacion_vt or 'sin datos'}")
        print(f"Reserva: {decision_result.get('reserva')}")
        if decision_result.get('despliegue_reserva'):
            print(f"Despliegue de reserva: {decision_result['despliegue_reserva']}")
        print(f"Excluidas por concentración: {decision_result.get('excluidas_concentracion') or 'ninguna'}")
        print("HTML guardado en reporte_prueba.html")
        email_exitoso = True
    else:
        logger.info("Enviando correo...")
        email_exitoso = html_generator.enviar_correo(html, fecha_hora, settings)

    # 10. Actualizar estado transaccional
    if dry_run:
        logger.info("Modo prueba: no se registran transacciones ni CSV/BD.")
    elif email_exitoso and db_conn:
        try:
            logger.info("Actualizando estado transaccional...")
            state.registrar_transacciones(
                db_conn,
                decision_result,
                decision_result['resultados'],
                usd_clp,
                fecha_hora
            )
            state.actualizar_maximos(db_conn, decision_result['resultados'], fecha_hora)
            logger.info("Estado transaccional actualizado exitosamente.")
        except Exception as e:
            logger.error(f"Error al actualizar estado transaccional: {e}")
    else:
        if not email_exitoso:
            logger.warning("Email no enviado. Estado transaccional no actualizado.")
        if not db_conn:
            logger.warning("No hay conexión a la base de datos. Estado transaccional no actualizado.")

    # Cerrar conexión a la base de datos
    if db_conn:
        try:
            db_conn.close()
            logger.info("Conexión a la base de datos cerrada.")
        except Exception as e:
            logger.error(f"Error al cerrar conexión a la base de datos: {e}")

    logger.info("=" * 60)
    logger.info("Ejecución completada.")
    logger.info("=" * 60)

    if not email_exitoso:
        logger.error("El correo no se envió: terminando con código 1.")
        return 1
    if not export_ok:
        logger.error("La exportación de datos/estado.json falló: terminando con código 1.")
        return 1
    return 0

if __name__ == "__main__":
    try:
        sys.exit(main())
    except SystemExit:
        raise
    except Exception as e:
        logger.critical(f"Error crítico en la ejecución del bot: {e}")
        raise
