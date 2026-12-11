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
