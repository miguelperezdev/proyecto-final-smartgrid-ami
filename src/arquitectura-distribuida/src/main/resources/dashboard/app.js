// Dashboard del COD: la pagina lee la copia local que alimentan los avisos push del servidor (Observer).
'use strict';

const $ = (id) => document.getElementById(id);
let pollingMs = 5000;
let temporizador = null;

const num = (v, d = 1) => (v === null || v === undefined ? '-' : Number(v).toLocaleString('es-CO', { maximumFractionDigits: d }));
const fecha = (v) => (v ? new Date(v).toLocaleString('es-CO', { timeZone: 'America/Bogota' }) : '-');
const insignia = (estado) => `<span class="estado ${estado}">${estado}</span>`;
const esc = (s) => String(s ?? '').replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));

async function json(url, opciones) {
  const r = await fetch(url, opciones);
  const cuerpo = await r.json();
  if (!r.ok) throw new Error(cuerpo.error || r.statusText);
  return cuerpo;
}

async function iniciar() {
  pollingMs = 1000;
  const zonas = await json('/api/zonas');
  $('zona').innerHTML = zonas
    .map((z) => `<option value="${esc(z)}">${esc(z)}</option>`)
    .join('');
  $('zona').addEventListener('change', refrescar);
  $('soloCriticos').addEventListener('change', refrescarBalance);
  await refrescar();
  await refrescarBalance();
  temporizador = setInterval(refrescar, pollingMs);
  setInterval(refrescarBalance, Math.max(pollingMs * 6, 30000));
}

async function refrescar() {
  const zona = $('zona').value;
  try {
    const [estado, alarmas, _] = await Promise.all([
      json('/api/estado?zona=' + encodeURIComponent(zona)),
      json('/api/alarmas?zona=' + encodeURIComponent(zona)),
      json('/api/estado?zona=' + encodeURIComponent(zona)),
    ]);
    $('actualizado').textContent = 'actualizado ' + fecha(estado.generado);
    $('resumen').innerHTML = Object.entries(estado.resumen).map(([k, v]) => `${insignia(k)} ${v}`).join(' &nbsp; ');
    $('transformadores').innerHTML = estado.transformadores.map((t) => `
      <tr>
        <td>${esc(t.transformerId)}</td><td>${esc(t.circuitId)}</td><td>${insignia(t.estado)}</td>
        <td>${esc(t.ultimoEvento ?? '-')}</td><td class="num">${num(t.ultimoVoltaje)}</td>
        <td class="num">${num(t.ultimaPotenciaKw, 2)}</td><td class="num">${num(t.lecturas, 0)}</td>
        <td class="num">${t.alarmasAbiertas}</td><td>${fecha(t.ultimoTimestamp)}</td>
      </tr>`).join('');
    $('alarmas').innerHTML = alarmas.length === 0
      ? '<tr><td colspan="7">Sin alarmas pendientes en esta zona</td></tr>'
      : alarmas.map((a) => `
      <tr>
        <td>${a.id}</td><td>${insignia('CRITICO')} ${esc(a.evento)}</td><td>${esc(a.meterId)}</td>
        <td>${esc(a.transformerId)}</td><td>${fecha(a.timestamp)}</td><td>${esc(a.estado)}</td>
        <td>
          ${a.estado === 'ABIERTA' ? `<button data-id="${a.id}" data-accion="atender">Atender</button>` : ''}
          <button data-id="${a.id}" data-accion="normalizar">Normalizar</button>
        </td>
      </tr>`).join('');
    $('metricas').textContent = 'avisos recibidos: ' + estado.avisosRecibidos + '\nultimo aviso: ' + fecha(estado.ultimoAviso);
    $('polling').textContent = fecha(estado.ultimoAviso);
  } catch (e) {
    $('actualizado').textContent = 'error: ' + e.message;
  }
}

async function refrescarBalance() {
  try {
    const b = await json('/api/balance');
    const solo = $('soloCriticos').checked;
    $('corrida').textContent = b.idCorrida ? `(corrida ${b.idCorrida})` : '(sin corridas; ejecute el comando balance)';
    const filtro = (x) => !solo || x.clasificacion === 'CRITICO';
    $('balanceCircuitos').innerHTML = b.circuitos.filter(filtro).map((c) => `
      <tr><td>${c.anio}-${String(c.mes).padStart(2, '0')}</td><td>${esc(c.circuitId)}</td>
      <td class="num">${num(c.inyectadaKwh)}</td><td class="num">${num(c.registradaKwh)}</td>
      <td class="num">${num(c.porcentaje, 2)}</td><td class="num">${c.transformadoresCriticos} / ${c.transformadores}</td>
      <td>${insignia(c.clasificacion)}</td></tr>`).join('');
    $('balanceTransformadores').innerHTML = b.transformadores.filter(filtro).map((t) => `
      <tr><td>${t.anio}-${String(t.mes).padStart(2, '0')}</td><td>${esc(t.transformerId)}</td><td>${esc(t.circuitId)}</td>
      <td class="num">${num(t.inyectadaKwh)}</td><td class="num">${num(t.registradaKwh)}</td>
      <td class="num">${num(t.porcentaje, 2)}</td><td class="num">${t.alarmasTamper}</td>
      <td>${insignia(t.clasificacion)}</td></tr>`).join('');
  } catch (e) {
    $('corrida').textContent = 'error: ' + e.message;
  }
}

document.addEventListener('click', async (ev) => {
  const b = ev.target.closest('button[data-accion]');
  if (!b) return;
  b.disabled = true;
  try {
    await json(`/api/alarmas/${b.dataset.id}/${b.dataset.accion}`, { method: 'POST' });
  } catch (e) {
    alert(e.message);
  }
  await refrescar();
});

iniciar().catch((e) => { $('actualizado').textContent = 'error: ' + e.message; });
