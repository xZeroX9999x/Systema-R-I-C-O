# Esquema de datos publicados por el bot (contrato bot ↔ app Android)

Archivos en `datos/` de la rama `main`. JSON UTF-8, `version_esquema` = 1. Números `NaN`/`inf` se publican como `null`. Fechas: ISO 8601 UTC (`2026-12-12T14:00:00Z`) o `YYYY-MM-DD` cuando es solo día.

## `datos/estado.json` — lo escribe `rico_bot.py` en cada ejecución semanal

```jsonc
{
  "version_esquema": 1,
  "generado_en": "2026-12-12T14:00:00Z",
  "usd_clp": 950.12,
  "config": {                       // espejo de modules/config.py (la app usa estos umbrales)
    "presupuesto_mensual": 50000, "aporte_etf_mensual": 30000, "aporte_acciones_mensual": 17500,
    "aporte_cash_mensual": 2500, "asignacion_acciones": [12500, 10000], "monto_minimo_accion": 5000,
    "etfs_core": ["VT", "BND"], "acciones_tacticas": ["NVDA", "..."], "vigilancia_buffett": ["AAPL", "..."],
    "etf_momentum_corto_meses": 6, "etf_momentum_largo_meses": 12,
    "etf_pausa_rsi_mensual": 80, "etf_pausa_dist_ma200_pct": 25,
    "accion_rsi_max_compra": 60, "accion_momentum_min_3m": -10, "accion_volumen_min_ratio": 0.6,
    "accion_surge_pct_semanal": 15.0, "accion_surge_rsi_min": 70, "accion_trailing_stop_pct": 15.0,
    "accion_venta_fases": [ {"fase": "FASE_1", "rsi": 72, "vender_pct": 25, "etiqueta": "..."}, "... FASE_2, FASE_3" ],
    "mercado_alerta_vt_rsi_semanal": 78, "mercado_alerta_volatilidad": 35, "mercado_alerta_dist_ma200_pct": 20,
    "max_peso_accion": 0.10, "reserva_caida_vt_pct": 15.0, "risk_target": 0.02,
    "atr_periodo_stop": 14, "atr_periodo_trailing": 22, "atr_mult_stop_inicial": 2.0, "atr_mult_trailing": 3.0,
    "objetivo_r_parcial": 2.0, "venta_parcial_pct": 33    // niveles ATR (claves añadidas, esquema sigue en 1)
  },
  "regimen": {"estado": "NORMAL|CAUTELA|ERROR", "pausar_acciones": false, "mensaje": ""},
  "decision": {
    "etf": {"simbolo": "VT|null", "monto": 30000, "razon": ""},
    "acciones": [ {"simbolo": "TTWO", "monto": 12500, "razon": ""} ],
    "reserva_cash": 2500, "total_asignado": 50000, "mensaje": "",
    "compra_mes_registrada": "2026-12-05|null",
    "sugerencia_sin_presupuesto": {"etf": {}, "acciones": []} ,   // o null
    "despliegue_reserva": {"simbolo": "VT", "monto": 0, "razon": ""}, // o null
    "reserva": {"saldo_previo": 0, "aporte_mes": 0, "desplegado": 0, "saldo_nuevo": 0, "umbral_pct": 15.0, "caida_vt_pct": 7.08},
    "excluidas_concentracion": [ {"simbolo": "", "peso_actual_pct": 0, "peso_post_pct": 0, "tope_pct": 10} ]
  },
  "activos": [   // un objeto por ETF/acción analizado (mismas claves que analizar_etf/analizar_accion)
    {"simbolo": "NVDA", "tipo": "ETF|ACCION", "precio": 132.82, "rsi": 33.78, "rsi_semanal": 40.1, "rsi_mensual": 0,
     "momentum_3m": -20.1, "momentum_6m": -33.55, "momentum_12m": 0.0, "ma20": 130.0, "ma50": null, "ma200": 199.9,
     "volatilidad": 108.27, "vol_ratio": 0.71, "tendencia": "ALCISTA|BAJISTA|NEUTRAL|SIN DATOS",
     "distancia_ma200": -33.6, "distancia_max": 44.0, "max_52": 237.0, "surge_semanal": 1.2,
     "score": 28.22, "senal": "COMPRAR|ESPERAR|PRECAUCION|SENAL DEBIL|VENDER|TRAILING STOP|DCA MENSUAL|PAUSAR DCA",
     "razon": "", "circuit_breaker": false, "trailing_stop": true, "caida_desde_compra": 44.39,
     "alerta_venta": {"fase": "FASE_1", "pct_vender": 25, "etiqueta": "", "rsi": 72.5},   // o null
     "niveles_atr": {"atr_stop": 3.1, "atr_trailing": 3.4, "atr_pct": 2.3, "stop_sugerido": 126.6,
                     "objetivo_sugerido": 145.0, "accion_atr": null, "...": "con posición: más claves"}   // o null (ACCION; informativo)
    }
  ],
  "buffett": [   // TODOS los resultados de la lista de vigilancia (no solo oportunidades); faltantes se omiten
    {"simbolo": "KO", "precio_actual": 96.0, "valor_intrinseco": 60.1, "margen_seguridad": -59.7, "score_buffett": 75,
     "margen_bruto": 60.0, "margen_operativo": 29.0, "roe": 40.0, "anos_deuda": 4.1, "senal": "", "razon": "",
     "precio_sobre_valor": 1.6, "fcf_normalizado": 1.2e10}   // los dos últimos pueden ser null
  ],
  "backtest": {"sharpe": 0.47, "max_drawdown": -0.633, "win_rate": 0.4, "profit_factor": 1.2, "total_return": 0.1,
               "benchmark_return": 0.3, "reglas": "", "detailed": {"NVDA": {"...": 0}}},
  "comparacion_vt": {"origen": "operaciones|recomendaciones", "desde": "2026-04-19", "invertido_usd": 0,
                     "valor_estrategia_usd": 0, "valor_solo_vt_usd": 0, "rend_estrategia_pct": 0,
                     "rend_solo_vt_pct": 0, "diferencia_pp": 0},   // o {}
  "posiciones": { "NVDA": {"precio_compra": 212.15, "fecha_compra": "2026-05-02", "unidades": 1.21,
                           "invertido_usd": 256.6, "origen": "operaciones|bd|recomendaciones"} },
  "alertas": [ {"simbolo": "NVDA", "tipo": "TRAILING STOP|VENTA", "detalle": "Caída 44.4% desde el máximo posterior a la compra"} ]
}
```

## `datos/stops.json` — lo escribe `revisar_stops.py` cada día hábil

```jsonc
{
  "version_esquema": 1,
  "generado_en": "2026-12-15T21:30:00Z",
  "posiciones_revisadas": [ {"simbolo": "NVDA", "precio": 132.82, "caida_desde_compra": 44.39, "senal": "TRAILING STOP"} ],
  "alertas": [ {"simbolo": "NVDA", "tipo": "TRAILING STOP|VENTA", "detalle": ""} ]
}
```

## `operaciones.csv` — registro real (lo escriben el usuario, `operaciones.py` o la app)

Cabecera exacta: `fecha,ticker,tipo,monto_clp,precio,usd_clp,nota` · `fecha` YYYY-MM-DD · `tipo` COMPRA|VENTA ·
`precio` por unidad en la moneda del instrumento · unidades = monto_clp / usd_clp / precio.
La app lo edita con la API de contenidos de GitHub (GET → sha → PUT con el contenido completo + sha). Nunca reordena ni borra filas: solo añade al final.

## Paridad Python ↔ Kotlin (`android/app/src/test/resources/paridad.json`)

Lo genera en CI `python tests/generar_paridad.py <ruta_salida>` (no se versiona). La app Android lo usa en sus tests unitarios para comprobar que su port de las reglas da los mismos resultados que el bot.

```jsonc
{
  "version_esquema": 1,
  "config": { ...igual que estado.json.config... },
  "casos_activo": [
    {"nombre": "accion_alcista_sin_posicion", "tipo": "ETF|ACCION", "simbolo": "TEST",
     "fechas": ["2025-01-02", "..."], "cierres": [..], "maximos": [..], "minimos": [..], "volumenes": [..],   // maximos/minimos (High/Low) alineados con cierres
     "historico_compras": {"TEST": {"precio_compra": 100.0, "fecha_compra": "2025-06-01"}},   // o null
     "esperado": { ...dict devuelto por analizar_etf / analizar_accion... } }   // o null si devuelve None
  ],
  "casos_regimen":   [ {"vt": { ...activo ETF... } | null, "esperado": {...}} ],
  "casos_criterios": [ {"activo": {...}, "tipo": "ETF|ACCION", "tiene_posicion": false, "esperado": [["nombre", "detalle", true|false|null]]} ],
  "casos_monto":     [ {"activo": {...}, "tipo": "ETF|ACCION", "regimen": {...}, "esperado": [monto, "explicacion"]} ]
}
```
