# R-I-C-O Bot v5.0

Sistema autónomo de análisis de portafolio con **lógica dual**: buy-and-hold para ETFs diversificados + tácticas técnicas para acciones individuales. Ejecuta semanalmente en GitHub Actions y envía un reporte HTML por correo.

## Filosofía

La versión anterior (v3.0) trataba a todos los activos con las mismas reglas: RSI alto → vender, RSI bajo → comprar. Esto destruye valor en ETFs globales porque:

- **Dalbar 2024**: el inversor promedio que intenta hacer market timing pierde ~8% anual vs buy-and-hold.
- **J.P. Morgan**: perderse los 30 mejores días del mercado en los últimos 20 años reduce el retorno un 84%.
- **Evidencia**: los índices con 9.000+ acciones tienen deriva alcista estructural; el RSI solo funciona bien como señal de reversión en activos individuales con comportamiento mean-reverting.

v5.0 separa la lógica y mejora con:

- ✅ **Gestión de estado transaccional** con SQLite para trailing stop real
- ✅ **Backtesting vectorizado** para validación empírica de señales
- ✅ **Asignación por volatilidad targeting** (risk budgeting)
- ✅ **Contexto cualitativo** con LLM (solo informativo, no decisivo)
- ✅ **Precios ajustados** para evitar problemas con splits y dividendos

**ETFs core: VT + BND.** Cada mes se compra el de mejor score de momentum (VT renta variable global, BND renta fija), lo que funciona como momentum dual acciones/bonos.

## Estructura del proyecto

## Buscador manual (fuera del bot semanal)

Analiza **cualquier acción o ETF de Yahoo Finance** con las mismas reglas del bot, la tengas o no. Muestra la señal, los criterios (✔/✘), tu posición propia, el análisis Buffett (solo acciones), el régimen de mercado y un monto sugerido en CLP.

- **No** envía correo, **no** corre en GitHub Actions y **no** escribe en el CSV ni en la BD (solo lectura).
- Requisitos: `pip install -r requirements.txt`

```bash
python buscador.py                                  # interactivo ('salir' para terminar)
python buscador.py NVDA "coca cola" SQM-B.SN        # varios + tabla comparativa
python buscador.py "coca cola" --primero            # elige el primer candidato sin preguntar
python buscador.py AAPL --sin-buffett               # omite el análisis Buffett
```

Notas:
- Los tickers fuera de EE. UU. llevan el sufijo de Yahoo (`.SN` Santiago, `.MX` México…).
- El monto sugerido es hipotético: no descuenta lo ya comprado en el mes.

## Registro de operaciones reales

`operaciones.csv` (columnas `fecha,ticker,tipo,monto_clp,precio,usd_clp,nota`) guarda tus compras y ventas reales. Con **al menos una operación** válida, el bot usa **solo ese registro** para conocer tus posiciones (costo medio, fecha de compra, trailing stop); ignora la BD y las recomendaciones del histórico.

```bash
python operaciones.py compra NVDA 50000 --precio 120 --usd-clp 950   # registra una compra
python operaciones.py venta NVDA --todo                              # vende toda la posición
python operaciones.py venta NVDA 20000                               # venta parcial por monto
python operaciones.py listar                                         # posiciones abiertas
```

Sin `--precio` ni `--usd-clp` se consultan a Yahoo Finance. También puedes **editar `operaciones.csv` directamente en GitHub** (añadiendo una fila por operación); las filas inválidas se ignoran con un aviso.

## Alertas diarias de stops

`revisar_stops.py` revisa cada día hábil (lunes a viernes, 21:30 UTC, workflow `rico-stops.yml`) las posiciones abiertas en acciones y envía correo **solo si hay alerta** (trailing stop o alerta de venta por RSI). Es de solo lectura. Con `RICO_DRY_RUN=1` no envía correo y guarda `alerta_stops_prueba.html`.

## Reserva y tope de concentración

Las constantes están en `modules/config.py`:

- **Tope de concentración** (`MAX_PESO_ACCION`, 10 %): si comprar una acción dejaría su peso en la cartera por encima del tope, se excluye y la siguiente acción ocupa su lugar. Las excluidas aparecen en el reporte.
- **Reserva** (`APORTE_CASH_MENSUAL` más los aportes de acciones sin oportunidad o en modo cautela): se acumula en `historico_decisiones.csv` (filas `RESERVA`). Si VT cae `RESERVA_CAIDA_VT_PCT` (15 %) o más desde su máximo de 52 semanas, el saldo se despliega en VT.

## Comparación con solo VT

El reporte compara el valor real de tu estrategia con el que tendrías si cada aporte se hubiera invertido en VT el mismo día (usa `operaciones.csv` si existe; si no, las recomendaciones del histórico). Muestra el rendimiento de ambos y la diferencia en puntos porcentuales. Es solo lectura.

## Contexto con IA (opcional)

El reporte puede incluir un breve contexto cualitativo por acción (titulares reales de Yahoo Finance resumidos por un LLM; solo informativo). Se activa con los secrets del repositorio:

- `LLM_API_KEY`: clave del proveedor.
- `LLM_MODEL`: nombre del modelo.
- `LLM_BASE_URL`: endpoint compatible con OpenAI (se llama a `{LLM_BASE_URL}/chat/completions`), p. ej. DashScope para Qwen u OpenRouter.

Sin estos secrets la sección **no aparece**; ante un error de red no se inventa texto.

## Verificación

- El workflow `verificar.yml` corre en cada push a una rama distinta de `main` (y a mano): ejecuta los tests con `pytest`, el bot en modo prueba (`RICO_DRY_RUN=1`, sin correo), la revisión de stops y el buscador, y publica el resultado de cada paso como anotaciones; los HTML de prueba se suben como artefacto `reportes-prueba`.
- Los tests viven en `tests/` y no usan red. En local: `pip install -r requirements-dev.txt && pytest -q`.
- `rico-bot.yml` ejecuta `pytest -q` antes del bot: si fallan, el bot no corre y el job falla.
