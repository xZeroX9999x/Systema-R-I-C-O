from modules import buscador


def _accion(**extra):
    base = {"tipo": "ACCION", "rsi": 40.0, "momentum_3m": 5.0, "distancia_ma200": 3.0,
            "vol_ratio": 1.0, "surge_semanal": 1.0, "caida_desde_compra": 0.0,
            "trailing_stop": False}
    base.update(extra)
    return base


def _criterio(criterios, nombre):
    return next(c for c in criterios if c[0] == nombre)


def test_accion_sin_posicion_trailing_stop_no_aplica():
    criterios = buscador.evaluar_criterios(_accion(), tiene_posicion=False)
    nombre, detalle, cumple = _criterio(criterios, "Trailing stop")
    assert cumple is None
    assert "sin posición" in detalle


def test_accion_con_posicion_evalua_el_trailing_stop():
    ok = buscador.evaluar_criterios(_accion(), tiene_posicion=True)
    assert _criterio(ok, "Trailing stop")[2] is True

    saltado = buscador.evaluar_criterios(
        _accion(caida_desde_compra=20.0, trailing_stop=True), tiene_posicion=True)
    assert _criterio(saltado, "Trailing stop")[2] is False


def test_criterios_de_accion_reflejan_los_umbrales():
    criterios = buscador.evaluar_criterios(_accion(rsi=75.0, momentum_3m=-20.0), False)
    assert _criterio(criterios, "RSI diario permite comprar")[2] is False
    assert _criterio(criterios, "Momentum 3m no es cuchillo cayendo")[2] is False
    assert _criterio(criterios, "Precio sobre MA200")[2] is True


def test_criterios_de_etf():
    etf = {"tipo": "ETF", "rsi_mensual": 60.0, "distancia_ma200": 5.0,
           "tendencia": "ALCISTA", "momentum_6m": 3.0, "momentum_12m": -1.0}
    criterios = buscador.evaluar_criterios(etf, False)
    assert _criterio(criterios, "Momentum 6m positivo")[2] is True
    assert _criterio(criterios, "Momentum 12m positivo")[2] is False
