// Testes do cálculo do banco de horas: node teste-banco.js
const { calcular } = require('./banco');
const ok = (c, m) => { console.log((c ? 'OK  ' : 'FALHA ') + m); if (!c) process.exitCode = 1; };
const h = n => n * 60;

// Crédito de jan vence no fim de jul (6 meses); débito de fev consome o crédito de jan primeiro
let r = calcular({ hoje: '2026-03-15', prazoMeses: 6, lancamentos: [], meses: [
  { mes: '2026-01', extras: h(10), debitos: 0 }, { mes: '2026-02', extras: h(2), debitos: h(4) }, { mes: '2026-03', extras: 0, debitos: 0 }] });
ok(r.saldo === '08:00', 'saldo acumulado 10 - 2 = 8h (' + r.saldo + ')');
ok(r.meses[1].saldo === '08:00' && r.meses[1].saldoMes === '-02:00', 'extrato mensal');

// Vencimento: crédito de jan não compensado até agosto vira "vencido" (pagar como extra)
r = calcular({ hoje: '2026-08-10', prazoMeses: 6, lancamentos: [], meses: ['2026-01', '2026-02', '2026-03', '2026-04', '2026-05', '2026-06', '2026-07', '2026-08'].map((m, i) => ({ mes: m, extras: i ? 0 : h(5), debitos: 0 })) });
ok(r.vencidos === '05:00' && r.saldo === '00:00', 'crédito vencido sai do saldo e vai para pagar (' + r.vencidos + ')');

// Pagamento em folha quita os vencidos primeiro
r = calcular({ hoje: '2026-08-10', prazoMeses: 6, lancamentos: [{ data: '2026-08-05', categoria: 'pagamento', minutos: -h(5), motivo: 'folha' }], meses: ['2026-01', '2026-02', '2026-03', '2026-04', '2026-05', '2026-06', '2026-07', '2026-08'].map((m, i) => ({ mes: m, extras: i ? 0 : h(5), debitos: 0 })) });
ok(r.vencidos === '00:00' && r.saldo === '00:00', 'pagamento quita vencidos');

// Débito sem crédito vira saldo negativo, e créditos posteriores abatem a dívida
r = calcular({ hoje: '2026-02-20', prazoMeses: 6, lancamentos: [], meses: [{ mes: '2026-01', extras: 0, debitos: h(3) }, { mes: '2026-02', extras: h(1), debitos: 0 }] });
ok(r.saldo === '-02:00', 'saldo negativo abatido (' + r.saldo + ')');

// Alerta de crédito vencendo em 30 dias
r = calcular({ hoje: '2026-07-10', prazoMeses: 6, lancamentos: [{ data: '2026-01-01', categoria: 'saldoInicial', minutos: h(3), motivo: 'implantação' }], meses: ['2026-01', '2026-02', '2026-03', '2026-04', '2026-05', '2026-06', '2026-07'].map(m => ({ mes: m, extras: 0, debitos: 0 })) });
ok(r.vencendo.length === 1 && r.vencendo[0].vence === '2026-07-31', 'aviso de vencimento');

// Quem não participa não acumula
r = calcular({ hoje: '2026-02-20', participa: false, lancamentos: [], meses: [{ mes: '2026-01', extras: h(3), debitos: 0 }] });
ok(!r.participa && r.saldo === '00:00', 'não participante não acumula');
