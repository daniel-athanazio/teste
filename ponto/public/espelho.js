// Renderiza o espelho de ponto (usado no painel e no "Meu ponto")
window.renderEspelho = function (el, e) {
  function esc(s) { return String(s == null ? '' : s).replace(/[&<>"']/g, function (c) { return { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]; }); }
  function z(v) { return v === '00:00' ? '' : v; }
  var emp = e.empresa || {}, c = e.colaborador, mes = e.mes.split('-').reverse().join('/');
  var cpf = String(c.cpf).replace(/^(\d{3})(\d{3})(\d{3})(\d{2})$/, '$1.$2.$3-$4');
  var h = '<div class="esp"><h3>Espelho de ponto — ' + mes + '</h3>' +
    '<p><b>' + esc(emp.razaoSocial || '') + '</b> ' + esc(emp.documento ? ((emp.tipoId === 'cpf' ? 'CPF ' : 'CNPJ ') + emp.documento) : '') + '<br>' +
    'Colaborador: <b>' + esc(c.nome) + '</b> · CPF ' + cpf + (c.cargo ? ' · ' + esc(c.cargo) : '') + (c.admissao ? ' · Admissão ' + c.admissao.split('-').reverse().join('/') : '') + '</p>' +
    '<div style="overflow-x:auto"><table><thead><tr><th>Dia</th><th>Marcações</th><th>Previsto</th><th>Trabalhado</th><th>Saldo</th><th>Noturno*</th><th>Ocorrências</th></tr></thead><tbody>';
  e.dias.forEach(function (d) {
    var m = d.marcacoes.map(function (x) {
      var t = esc(x.hora);
      if (x.desconsiderada) return '<s title="' + esc(x.motivo) + '">' + t + '</s>';
      if (x.origem === 'I') return '<i title="' + esc(x.motivo) + '">' + t + '<sup>I</sup></i>';
      return t + (x.metodo === 'pin' ? '<sup>P</sup>' : '');
    }).join(' ');
    var oc = (d.feriado ? ['Feriado: ' + d.feriado] : []).concat(d.ocorrencia ? [(d.ocorrencia.categoria === 'folga' ? 'Folga compensatória (banco de horas): ' : 'Abonado: ') + d.ocorrencia.motivo] : []).concat(d.alertas);
    oc = oc.concat(d.marcacoes.filter(function (x) { return x.motivo; }).map(function (x) { return (x.origem === 'I' ? 'Incluída ' : 'Desconsiderada ') + x.hora + ': ' + x.motivo; }));
    h += '<tr class="' + (d.dia === 'dom' || d.feriado ? 'fds' : '') + '"><td>' + d.data.slice(8) + ' ' + d.dia + '</td><td>' + m + '</td><td>' + z(d.previsto) + '</td><td>' + z(d.trabalhado) +
      '</td><td class="' + (d.saldoMin > 0 ? 'pos' : d.saldoMin < 0 ? 'neg' : '') + '">' + (d.saldoMin ? d.saldo : '') + '</td><td>' + d.noturno + '</td><td class="oc">' + oc.map(esc).join('<br>') + '</td></tr>';
  });
  var t = e.totais;
  h += '</tbody></table></div><p class="tot">Previsto <b>' + t.previsto + '</b> · Trabalhado <b>' + t.trabalhado + '</b> · Extras <b>' + t.extras + '</b> · Débitos <b>' + t.debitos +
    '</b> · Saldo <b>' + t.saldo + '</b> · Noturno (hora reduzida) <b>' + t.noturnoReduzido + '</b></p>' +
    (e.banco ? '<p class="tot">Banco de horas: saldo anterior <b>' + e.banco.anterior + '</b> · saldo do mês <b>' + e.banco.mes + '</b>' +
      e.banco.lancamentos.map(function (l) { return ' · ' + ({ pagamento: 'pago em folha', saldoInicial: 'saldo inicial', ajuste: 'ajuste' })[l.categoria] + ' <b>' + l.horas + '</b> (' + esc(l.motivo) + ')'; }).join('') +
      ' · saldo atual <b>' + e.banco.atual + '</b></p>' : '') +
    '<p class="mut">I = marcação incluída por ajuste (com justificativa) · riscada = desconsiderada · P = registrada por PIN · *hora noturna reduzida (52min30s), das 22h às 5h. ' +
    'Variações de até 10 minutos no dia não são computadas (CLT art. 58 §1º). Código do espelho: ' + e.hash.slice(0, 16) + '</p>';
  if (e.assinatura) h += '<p class="' + (e.assinatura.valida ? 'ass ok' : 'ass err') + '">' + (e.assinatura.valida
    ? '✔ Assinado eletronicamente pelo colaborador em ' + new Date(e.assinatura.em).toLocaleString('pt-BR')
    : '⚠ O colaborador assinou em ' + new Date(e.assinatura.em).toLocaleString('pt-BR') + ', mas houve ajustes depois. Peça nova assinatura.') + '</p>';
  else h += '<p class="ass">Assinatura do colaborador: ______________________________ (pendente)</p>';
  el.innerHTML = h + '</div>';
};
