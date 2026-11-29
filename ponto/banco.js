// Banco de horas (CLT art. 59 §§ 2º, 5º e 6º)
// - Horas a mais viram crédito; horas a menos consomem os créditos mais antigos primeiro.
// - Cada crédito vence no fim do prazo (6 meses no acordo individual, até 12 no acordo coletivo).
//   O que vencer sem compensar deve ser pago como hora extra.
// - Lançamentos manuais: saldo inicial, pagamento em folha e ajustes, sempre com justificativa.
const { hhmm } = require('./jornada');

const mesMais = (mes, n) => { const [a, m] = mes.split('-').map(Number); const d = new Date(Date.UTC(a, m - 1 + n, 1)); return d.toISOString().slice(0, 7); };
const fimDoMes = mes => { const [a, m] = mes.split('-').map(Number); return new Date(Date.UTC(a, m, 0)).toISOString().slice(0, 10); };

// meses: [{ mes, extras, debitos }] em ordem; lancamentos: [{ data, minutos, categoria, motivo }]
function calcular({ meses, lancamentos, prazoMeses = 6, hoje, participa = true }) {
  if (!participa) {
    return {
      participa: false, prazoMeses,
      meses: meses.map(m => ({ mes: m.mes, extras: hhmm(m.extras), debitos: hhmm(m.debitos), saldoMes: hhmm(m.extras - m.debitos), lancamentos: [], saldo: '00:00', saldoMin: 0 })),
      saldo: '00:00', saldoMin: 0, credito: '00:00', divida: '00:00', vencidos: '00:00', vencidosMin: 0, vencendo: [],
    };
  }
  let creditos = [];   // { origem, min, vence }
  let divida = 0;      // horas devidas pelo colaborador (minutos)
  let vencidos = 0;    // créditos que passaram do prazo: pagar como extra
  const creditar = (min, origem) => {
    const x = Math.min(min, divida); divida -= x; min -= x;
    if (min > 0) creditos.push({ origem, min, vence: fimDoMes(mesMais(origem, prazoMeses)) });
  };
  const debitar = min => {
    for (const c of creditos) { const x = Math.min(min, c.min); c.min -= x; min -= x; if (!min) break; }
    creditos = creditos.filter(c => c.min > 0);
    divida += min;
  };
  const pagar = min => { const x = Math.min(min, vencidos); vencidos -= x; min -= x; debitar(min); };
  const vencer = ate => { for (const c of creditos) if (c.vence < ate) { vencidos += c.min; c.min = 0; } creditos = creditos.filter(c => c.min > 0); };
  const saldo = () => creditos.reduce((t, c) => t + c.min, 0) - divida;

  const lancs = [...lancamentos].sort((a, b) => a.data.localeCompare(b.data));
  const out = [];
  for (const m of meses) {
    vencer(`${m.mes}-01`);
    const liquido = m.extras - m.debitos;
    if (liquido > 0) creditar(liquido, m.mes); else if (liquido < 0) debitar(-liquido);
    const doMes = lancs.filter(l => l.data.slice(0, 7) === m.mes);
    for (const l of doMes) {
      if (l.categoria === 'pagamento') pagar(Math.abs(l.minutos));
      else if (l.minutos > 0) creditar(l.minutos, m.mes);
      else debitar(-l.minutos);
    }
    out.push({
      mes: m.mes, extras: hhmm(m.extras), debitos: hhmm(m.debitos), saldoMes: hhmm(liquido),
      lancamentos: doMes.map(l => ({ ...l, horas: hhmm(l.categoria === 'pagamento' ? -Math.abs(l.minutos) : l.minutos) })),
      saldo: hhmm(saldo()), saldoMin: saldo(),
    });
  }
  vencer(hoje);
  const em30 = new Date(Date.parse(hoje) + 30 * 86400000).toISOString().slice(0, 10);
  return {
    participa: true, prazoMeses, meses: out,
    saldo: hhmm(saldo()), saldoMin: saldo(),
    credito: hhmm(creditos.reduce((t, c) => t + c.min, 0)), creditoMin: creditos.reduce((t, c) => t + c.min, 0), divida: hhmm(divida),
    vencidos: hhmm(vencidos), vencidosMin: vencidos,
    vencendo: creditos.filter(c => c.vence <= em30).map(c => ({ origem: c.origem, horas: hhmm(c.min), vence: c.vence })),
  };
}

module.exports = { calcular, mesMais };
