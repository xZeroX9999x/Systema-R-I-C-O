import pytest

from modules.allocation import calcular_monto_vol_target


def test_monto_nunca_supera_el_capital():
    for vol in (0.5, 5, 15, 30, 60, 100):
        assert 0 <= calcular_monto_vol_target(100.0, vol, 0.02, 17500) <= 17500


def test_monto_decrece_al_subir_la_volatilidad():
    # riesgo bajo para que ningún caso quede topado por el capital
    montos = [calcular_monto_vol_target(100.0, vol, 0.005, 50000) for vol in (10, 20, 40, 80)]
    assert all(m < 50000 for m in montos)
    assert montos == sorted(montos, reverse=True)
    assert len(set(montos)) == len(montos)


def test_volatilidad_baja_se_topa_en_el_capital():
    assert calcular_monto_vol_target(100.0, 10, 0.02, 17500) == pytest.approx(17500)
