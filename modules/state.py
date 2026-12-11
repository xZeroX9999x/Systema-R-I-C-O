# ============================================================================
#  MÓDULO 2 — GESTIÓN DE ESTADO TRANSACTIONAL (CORREGIDO)
# ============================================================================

import sqlite3
import os
import csv
import logging
from datetime import datetime
from typing import Dict, List, Optional

from .config import load_settings

logger = logging.getLogger(__name__)


def get_db_connection() -> sqlite3.Connection:
    settings = load_settings()
    db_path = settings['DB_PATH']
    db_dir = os.path.dirname(db_path)
    if db_dir and not os.path.exists(db_dir):
        os.makedirs(db_dir, exist_ok=True)
        logger.info(f"Directorio creado: {db_dir}")
    try:
        conn = sqlite3.connect(db_path)
        conn.execute("PRAGMA journal_mode=WAL")
        return conn
    except sqlite3.Error as e:
        logger.error(f"Error conectando a SQLite: {e}")
        raise RuntimeError(f"No se pudo abrir {db_path}") from e


def init_db(conn: sqlite3.Connection) -> None:
    cursor = conn.cursor()
    cursor.execute('''
    CREATE TABLE IF NOT EXISTS posiciones (
        ticker TEXT PRIMARY KEY,
        tipo TEXT NOT NULL,
        precio_compra REAL NOT NULL,
        cantidad REAL NOT NULL,
        fecha_compra TEXT NOT NULL,
        maximo_desde_compra REAL NOT NULL,
        estado TEXT CHECK(estado IN ('ACTIVA', 'CERRADA')) DEFAULT 'ACTIVA',
        ultima_actualizacion TEXT NOT NULL
    )
    ''')
    cursor.execute('''
    CREATE TABLE IF NOT EXISTS transacciones (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        ticker TEXT NOT NULL,
        fecha TEXT NOT NULL,
        tipo TEXT NOT NULL CHECK(tipo IN ('COMPRA', 'VENTA')),
        cantidad REAL NOT NULL,
        precio REAL NOT NULL,
        monto REAL NOT NULL,
        comision REAL NOT NULL,
        estado TEXT CHECK(estado IN ('PENDIENTE', 'EJECUTADA')) DEFAULT 'EJECUTADA'
    )
    ''')
    conn.commit()


def load_positions(conn: sqlite3.Connection) -> Dict[str, Dict]:
    init_db(conn)
    cursor = conn.cursor()
    cursor.execute("""
        SELECT ticker, tipo, precio_compra, cantidad, fecha_compra, maximo_desde_compra, estado
        FROM posiciones WHERE estado = 'ACTIVA'
    """)
    return {
        row[0]: {
            'ticker': row[0],
            'tipo': row[1],
            'precio_compra': row[2],
            'cantidad': row[3],
            'fecha_compra': row[4],
            'maximo_desde_compra': row[5],
            'estado': row[6]
        }
        for row in cursor.fetchall()
    }


def _leer_compras_csv(csv_path: str) -> List[Dict]:
    """Filas del histórico con monto asignado > 0 (compras recomendadas y registradas)."""
    compras = []
    if not os.path.exists(csv_path):
        return compras
    try:
        with open(csv_path, newline='', encoding='utf-8') as f:
            for row in csv.DictReader(f):
                try:
                    monto = float(row.get('monto_clp') or 0)
                    precio = float(row.get('precio_usd') or 0)
                except ValueError:
                    continue
                try:
                    usd_clp = float(row.get('usd_clp') or 0)
                except ValueError:
                    usd_clp = 0.0
                fecha = (row.get('fecha') or '')[:10]
                if monto > 0 and precio > 0 and len(fecha) == 10:
                    compras.append({'ticker': row['ticker'], 'fecha': fecha,
                                    'monto': monto, 'precio': precio,
                                    'usd_clp': usd_clp})
    except Exception as e:
        logger.warning(f"No se pudo leer {csv_path}: {e}")
    return compras


def cargar_operaciones(path: str) -> List[Dict]:
    """
    Lee el registro de operaciones reales (operaciones.csv), ordenado por fecha.
    Ignora filas inválidas con un warning que indica la línea.
    """
    operaciones: List[Dict] = []
    if not path or not os.path.exists(path):
        return operaciones
    try:
        with open(path, newline='', encoding='utf-8') as f:
            lector = csv.DictReader(f)
            for fila in lector:
                linea = lector.line_num
                try:
                    fecha = (fila.get('fecha') or '').strip()
                    datetime.strptime(fecha, '%Y-%m-%d')
                    ticker = (fila.get('ticker') or '').strip()
                    tipo = (fila.get('tipo') or '').strip().upper()
                    monto = float(fila.get('monto_clp') or 0)
                    precio = float(fila.get('precio') or 0)
                    usd_clp = float(fila.get('usd_clp') or 0)
                except (ValueError, TypeError) as e:
                    logger.warning(f"{path}: línea {linea} inválida, se ignora ({e})")
                    continue
                if (not ticker or tipo not in ('COMPRA', 'VENTA')
                        or not (monto > 0 and precio > 0 and usd_clp > 0)):
                    logger.warning(f"{path}: línea {linea} inválida, se ignora (ticker/tipo/números)")
                    continue
                operaciones.append({
                    'fecha': fecha, 'ticker': ticker, 'tipo': tipo,
                    'monto_clp': monto, 'precio': precio, 'usd_clp': usd_clp,
                    'nota': (fila.get('nota') or '').strip(),
                })
    except Exception as e:
        logger.warning(f"No se pudo leer {path}: {e}")
    operaciones.sort(key=lambda o: o['fecha'])   # sort estable: conserva el orden dentro del mismo día
    return operaciones


def posiciones_desde_operaciones(operaciones: List[Dict]) -> Dict[str, Dict]:
    """
    Posiciones abiertas a partir de operaciones reales (costo medio).
    Una venta reduce unidades al costo medio sin cambiarlo. Si las unidades
    llegan a ~0 la posición se cierra; una compra posterior abre una nueva.
    """
    EPS = 1e-9
    abiertas: Dict[str, Dict] = {}
    for op in sorted(operaciones, key=lambda o: o['fecha']):
        t = op['ticker']
        unidades_op = op['monto_clp'] / op['usd_clp'] / op['precio']
        if op['tipo'] == 'COMPRA':
            p = abiertas.get(t)
            if p is None:
                abiertas[t] = {'unidades': unidades_op,
                               'costo': unidades_op * op['precio'],
                               'fecha_compra': op['fecha']}
            else:
                p['unidades'] += unidades_op
                p['costo'] += unidades_op * op['precio']
        else:  # VENTA
            p = abiertas.get(t)
            if p is None:
                logger.warning(f"Venta de {t} ({op['fecha']}) sin posición abierta: se ignora")
                continue
            vendidas = unidades_op
            if vendidas > p['unidades'] + EPS:
                logger.warning(f"Venta de {t} ({op['fecha']}) supera las unidades disponibles: se recorta a 0")
                vendidas = p['unidades']
            medio = p['costo'] / p['unidades']
            p['unidades'] -= vendidas
            p['costo'] -= vendidas * medio
            if p['unidades'] <= EPS:
                del abiertas[t]

    return {
        t: {
            'precio_compra': round(p['costo'] / p['unidades'], 4),
            'fecha_compra': p['fecha_compra'],
            'unidades': p['unidades'],
            'invertido_usd': p['costo'],
        }
        for t, p in abiertas.items()
    }


def registrar_operacion(path: str, fecha: str, ticker: str, tipo: str,
                        monto_clp: float, precio: float, usd_clp: float,
                        nota: str = "") -> None:
    """Valida y AÑADE una fila a operaciones.csv (crea el archivo con cabecera si no existe)."""
    tipo = (tipo or '').strip().upper()
    if tipo not in ('COMPRA', 'VENTA'):
        raise ValueError(f"tipo inválido: {tipo!r} (use COMPRA o VENTA)")
    try:
        datetime.strptime(fecha, '%Y-%m-%d')
    except (ValueError, TypeError):
        raise ValueError(f"fecha inválida: {fecha!r} (use YYYY-MM-DD)")
    ticker = (ticker or '').strip()
    if not ticker:
        raise ValueError("ticker vacío")
    for nombre, valor in (('monto_clp', monto_clp), ('precio', precio), ('usd_clp', usd_clp)):
        if not isinstance(valor, (int, float)) or not valor > 0:
            raise ValueError(f"{nombre} debe ser un número > 0 (recibido: {valor!r})")
    nuevo = not os.path.exists(path) or os.path.getsize(path) == 0
    with open(path, 'a', newline='', encoding='utf-8') as f:
        w = csv.writer(f)
        if nuevo:
            w.writerow(['fecha', 'ticker', 'tipo', 'monto_clp', 'precio', 'usd_clp', 'nota'])
        w.writerow([fecha, ticker, tipo, monto_clp, precio, usd_clp, nota])


def get_historico_compras(posiciones: Dict[str, Dict],
                          csv_path: Optional[str] = None,
                          operaciones_path: Optional[str] = None) -> Dict[str, Dict]:
    """
    Precio medio, fecha de la primera compra, unidades e invertido USD por ticker.
    Si hay un registro de operaciones reales válido, se usa SOLO ese (ignora BD y
    CSV de recomendaciones). Si no, combina la BD SQLite con el CSV versionado en
    git (la BD puede no existir entre ejecuciones de GitHub Actions; el CSV sí
    persiste). Si un ticker está en ambos, manda la BD.
    Cada entrada trae 'origen': 'operaciones' | 'bd' | 'recomendaciones'.
    """
    if operaciones_path:
        ops = cargar_operaciones(operaciones_path)
        if ops:
            logger.info("Posiciones desde registro de operaciones reales")
            return {t: dict(p, origen='operaciones')
                    for t, p in posiciones_desde_operaciones(ops).items()}

    historico: Dict[str, Dict] = {}

    if csv_path:
        unidades: Dict[str, float] = {}
        coste: Dict[str, float] = {}
        unidades_reales: Dict[str, float] = {}
        invertido: Dict[str, float] = {}
        for c in _leer_compras_csv(csv_path):
            t = c['ticker']
            q = c['monto'] / c['precio']   # unidades relativas: el tipo de cambio se cancela en el promedio
            unidades[t] = unidades.get(t, 0.0) + q
            coste[t] = coste.get(t, 0.0) + q * c['precio']
            if c.get('usd_clp', 0) > 0:
                unidades_reales[t] = unidades_reales.get(t, 0.0) + c['monto'] / c['usd_clp'] / c['precio']
                invertido[t] = invertido.get(t, 0.0) + c['monto'] / c['usd_clp']
            if t not in historico or c['fecha'] < historico[t]['fecha_compra']:
                historico[t] = {'precio_compra': 0.0, 'fecha_compra': c['fecha']}
        for t in historico:
            historico[t]['precio_compra'] = round(coste[t] / unidades[t], 4)
            historico[t]['unidades'] = unidades_reales.get(t, 0.0)
            historico[t]['invertido_usd'] = invertido.get(t, 0.0)
            historico[t]['origen'] = 'recomendaciones'

    for ticker, pos in posiciones.items():
        cantidad = pos.get('cantidad') or 0.0
        historico[ticker] = {
            'precio_compra': pos['precio_compra'],
            'fecha_compra': (pos.get('fecha_compra') or '')[:10],
            'unidades': cantidad,
            'invertido_usd': cantidad * pos['precio_compra'],
            'origen': 'bd',
        }
    return historico


def fecha_compra_del_mes(csv_path: str, hoy: Optional[datetime] = None) -> Optional[str]:
    """Fecha (YYYY-MM-DD) de la primera compra registrada en el mes en curso, o None."""
    mes = (hoy or datetime.utcnow()).strftime('%Y-%m')
    fechas = sorted(c['fecha'] for c in _leer_compras_csv(csv_path) if c['fecha'].startswith(mes))
    return fechas[0] if fechas else None


def saldo_reserva(csv_path: str) -> float:
    """
    Saldo de la reserva: suma de monto_clp de las filas con ticker RESERVA
    (positivas = aportes, negativas = despliegues). Sin filas → 0.
    """
    saldo = 0.0
    if not csv_path or not os.path.exists(csv_path):
        return saldo
    try:
        with open(csv_path, newline='', encoding='utf-8') as f:
            for row in csv.DictReader(f):
                if (row.get('ticker') or '').strip() != 'RESERVA':
                    continue
                try:
                    saldo += float(row.get('monto_clp') or 0)
                except ValueError:
                    continue
    except Exception as e:
        logger.warning(f"No se pudo leer {csv_path}: {e}")
    return saldo


def registrar_transacciones(
    conn: sqlite3.Connection,
    decision_result: Dict,
    resultados: List[Dict],
    usd_clp: float,
    fecha_hora: str
) -> None:
    cursor = conn.cursor()
    settings = load_settings()

    # Compras a registrar: ETF core, despliegue de reserva (en VT) y acciones tácticas
    compras = []
    etf = decision_result.get('etf', {})
    if etf.get('simbolo'):
        compras.append((etf['simbolo'], etf['monto'], 'ETF'))
    despliegue = decision_result.get('despliegue_reserva') or {}
    if despliegue.get('simbolo') and despliegue.get('monto', 0) > 0:
        compras.append((despliegue['simbolo'], despliegue['monto'], 'ETF'))
    for acc in decision_result.get('acciones', []):
        compras.append((acc['simbolo'], acc['monto'], 'ACCION'))

    for ticker, monto, tipo_activo in compras:
        precio = next((r['precio'] for r in resultados if r and r['simbolo'] == ticker), 0.0)
        if precio > 0:
            # Conversión correcta usando tipo de cambio (CLP / (USD * TASA))
            cantidad = monto / (precio * usd_clp)
            comision = monto * settings['COMISION']

            cursor.execute(
                "INSERT INTO transacciones (ticker, fecha, tipo, cantidad, precio, monto, comision) VALUES (?, ?, ?, ?, ?, ?, ?)",
                (ticker, fecha_hora, 'COMPRA', cantidad, precio, monto, comision)
            )
            cursor.execute(
                "SELECT precio_compra, cantidad FROM posiciones WHERE ticker = ? AND estado = 'ACTIVA'", (ticker,)
            )
            row = cursor.fetchone()
            if row:
                p_old, q_old = row
                q_new = q_old + cantidad
                p_new = (p_old * q_old + precio * cantidad) / q_new
                cursor.execute(
                    "UPDATE posiciones SET precio_compra = ?, cantidad = ?, maximo_desde_compra = MAX(maximo_desde_compra, ?), ultima_actualizacion = ? WHERE ticker = ?",
                    (p_new, q_new, precio, fecha_hora, ticker)
                )
            else:
                cursor.execute(
                    "INSERT INTO posiciones (ticker, tipo, precio_compra, cantidad, fecha_compra, maximo_desde_compra, estado, ultima_actualizacion) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                    (ticker, tipo_activo, precio, cantidad, fecha_hora, precio, 'ACTIVA', fecha_hora)
                )

    conn.commit()
    logger.info("Transacciones registradas en SQLite de forma balanceada.")

    # 3. ACTUALIZAR HISTÓRICO CSV PARA GITHUB ACTIONS (CORRECCIÓN)
    csv_path = "historico_decisiones.csv"
    if os.path.exists(csv_path):
        try:
            regimen_estado = decision_result.get('regimen', {}).get('estado', 'NORMAL')
            with open(csv_path, mode='a', newline='', encoding='utf-8') as f:
                writer = csv.writer(f)
                for r in resultados:
                    if not r:
                        continue
                    
                    # Calcular el monto adjudicado a este ticker específico
                    monto_asignado = 0
                    if decision_result.get('etf', {}).get('simbolo') == r['simbolo']:
                        monto_asignado = decision_result['etf']['monto']
                    for a in decision_result.get('acciones', []):
                        if a['simbolo'] == r['simbolo']:
                            monto_asignado = a['monto']
                    if despliegue.get('simbolo') == r['simbolo']:
                        monto_asignado += despliegue.get('monto', 0)

                    # Mapeo idéntico de cabeceras estructurales
                    writer.writerow([
                        fecha_hora,
                        r.get('simbolo'),
                        r.get('tipo'),
                        r.get('precio'),
                        r.get('rsi'),
                        r.get('rsi_semanal'),
                        r.get('rsi_mensual'),
                        r.get('momentum_6m'),
                        r.get('momentum_12m'),
                        r.get('ma20'),
                        r.get('ma200'),
                        r.get('volatilidad'),
                        r.get('vol_ratio'),
                        r.get('tendencia'),
                        r.get('score'),
                        r.get('senal'),
                        monto_asignado,
                        usd_clp,
                        regimen_estado
                    ])
                # Movimiento de la reserva: aporte del mes menos lo desplegado (puede ser negativo)
                if decision_result.get('total_asignado', 0) > 0:
                    movimiento = (decision_result.get('reserva_cash', 0)
                                  - (despliegue.get('monto', 0) if despliegue else 0))
                    fila = [''] * 19
                    fila[0] = fecha_hora
                    fila[1] = 'RESERVA'
                    fila[2] = 'CASH'
                    fila[16] = movimiento
                    fila[17] = usd_clp
                    fila[18] = regimen_estado
                    writer.writerow(fila)
            logger.info("Archivo log histórico CSV sincronizado correctamente.")
        except Exception as csv_err:
            logger.error(f"Fallo al registrar líneas en histórico CSV: {csv_err}")


def actualizar_maximos(conn: sqlite3.Connection, resultados: List[Dict], fecha_hora: str) -> None:
    cursor = conn.cursor()
    for r in resultados:
        if not r:
            continue
        ticker = r['simbolo']
        precio_actual = r['precio']
        cursor.execute(
            "UPDATE posiciones SET maximo_desde_compra = MAX(maximo_desde_compra, ?), ultima_actualizacion = ? WHERE ticker = ? AND estado = 'ACTIVA'",
            (precio_actual, fecha_hora, ticker)
        )
    conn.commit()
