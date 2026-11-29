// Espelho de ponto: horas trabalhadas, saldo, adicional noturno e alertas da CLT.
const min = h => { const [a, b] = h.split(':').map(Number); return a * 60 + b; };
const hhmm = m => { const s = m < 0 ? '-' : ''; m = Math.abs(Math.round(m)); return `${s}${String(Math.floor(m / 60)).padStart(2, '0')}:${String(m % 60).padStart(2, '0')}`; };
const DIAS = ['dom', 'seg', 'ter', 'qua', 'qui', 'sex', 'sáb'];

// "08:00-12:00 13:00-17:00" -> minutos previstos
function previsto(texto) {
  return String(texto || '').split(/\s+/).filter(Boolean).reduce((t, faixa) => {
    const [a, b] = faixa.split('-'); return a && b ? t + Math.max(0, min(b) - min(a)) : t;
  }, 0);
}
// Minutos entre 22h e 5h (hora noturna urbana, art. 73)
function noturno(ini, fim) {
  const sobre = (a, b) => Math.max(0, Math.min(fim, b) - Math.max(ini, a));
  return sobre(0, 300) + sobre(1320, 1440);
}

// ocorrencias: { 'AAAA-MM-DD': { categoria: 'folga' | 'abono', motivo } }
function espelho({ colaborador, marcacoes, mes, hoje = '9999-12-31', feriados = [], ocorrencias = {}, tolerancia = { diaria: 10 } }) {
  const [ano, m] = mes.split('-').map(Number);
  const nDias = new Date(Date.UTC(ano, m, 0)).getUTCDate();
  const porDia = {};
  for (const x of marcacoes) (porDia[x.data] ||= []).push(x);
  const dias = [];
  const tot = { trabalhado: 0, previsto: 0, extras: 0, debitos: 0, noturno: 0 };
  let ultimaSaidaAnterior = null; // minutos absolutos desde o início do mês

  for (let d = 1; d <= nDias; d++) {
    const data = `${mes}-${String(d).padStart(2, '0')}`;
    const dow = new Date(Date.UTC(ano, m - 1, d)).getUTCDay();
    const feriado = feriados.find(f => f.data === data);
    const lista = porDia[data] || [];
    const validas = lista.filter(x => !x.desconsiderada).map(x => min(x.hora));
    // não cobra dias futuros, antes da admissão ou depois do desligamento
    const foraDoContrato = data > hoje || (colaborador.admissao && data < colaborador.admissao) || (colaborador.desligadoEm && data > colaborador.desligadoEm.slice(0, 10));
    const oc = ocorrencias[data];
    // abono (atestado, etc.): o dia não é cobrado. Folga compensatória: o dia é cobrado e sai do banco de horas
    const prev = feriado || foraDoContrato || oc?.categoria === 'abono' ? 0 : previsto(colaborador.jornada?.[dow]);
    const alertas = [];
    let trab = 0, not = 0, maiorIntervalo = 0;
    for (let i = 0; i + 1 < validas.length; i += 2) {
      trab += validas[i + 1] - validas[i];
      not += noturno(validas[i], validas[i + 1]);
      if (i > 0) maiorIntervalo = Math.max(maiorIntervalo, validas[i] - validas[i - 1]);
    }
    if (validas.length % 2) alertas.push('Marcação ímpar: falta entrada ou saída');
    if (trab > 360 && maiorIntervalo < 60) alertas.push('Intervalo menor que 1h (art. 71)');
    else if (trab > 240 && trab <= 360 && maiorIntervalo < 15) alertas.push('Intervalo menor que 15 min (art. 71 §1º)');
    if (trab - prev > 120 && prev > 0) alertas.push('Mais de 2h extras no dia (art. 59)');
    if (validas.length) {
      const inicio = (d - 1) * 1440 + validas[0];
      if (ultimaSaidaAnterior != null && inicio - ultimaSaidaAnterior < 660) alertas.push('Menos de 11h entre jornadas (art. 66)');
      if (validas.length >= 2) ultimaSaidaAnterior = (d - 1) * 1440 + validas[validas.length - (validas.length % 2 ? 2 : 1)];
    }
    if (!validas.length && prev > 0 && !oc) alertas.push('Sem marcações');

    // Art. 58 §1º: variações de até 10 min no dia não são computadas (nem como extra, nem como desconto)
    let saldo = trab - prev;
    if (prev > 0 && validas.length && Math.abs(saldo) <= tolerancia.diaria) saldo = 0;

    tot.trabalhado += trab; tot.previsto += prev; tot.noturno += not;
    if (saldo > 0) tot.extras += saldo; else tot.debitos -= saldo;
    dias.push({
      data, dia: DIAS[dow], feriado: feriado?.nome || null, marcacoes: lista,
      ocorrencia: oc ? { categoria: oc.categoria, motivo: oc.motivo } : null,
      trabalhado: hhmm(trab), previsto: hhmm(prev), saldo: hhmm(saldo), saldoMin: saldo,
      noturno: not ? hhmm(not * 60 / 52.5) : '', alertas,
    });
  }
  return {
    colaborador: { id: colaborador.id, nome: colaborador.nome, cpf: colaborador.cpf, cargo: colaborador.cargo, admissao: colaborador.admissao },
    mes, dias,
    extrasMin: tot.extras, debitosMin: tot.debitos,
    totais: {
      trabalhado: hhmm(tot.trabalhado), previsto: hhmm(tot.previsto), extras: hhmm(tot.extras),
      debitos: hhmm(tot.debitos), saldo: hhmm(tot.extras - tot.debitos), noturnoReduzido: hhmm(tot.noturno * 60 / 52.5),
    },
  };
}

module.exports = { espelho, previsto, hhmm };
