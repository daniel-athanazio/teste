// Teste de ponta a ponta da API: npm test
const os = require('os'), path = require('path'), fsx = require('fs');
process.argv[2] = fsx.mkdtempSync(path.join(os.tmpdir(), 'ponto-teste-'));
process.env.DATA_DIR = process.argv[2];
const { app, reg } = require('./server.js');
const srv = app.listen(0, async () => {
  const B = `http://127.0.0.1:${srv.address().port}`;
  let cookie = '';
  const call = async (m, u, b, h = {}) => {
    const r = await fetch(B + u, { method: m, headers: { 'Content-Type': 'application/json', cookie, ...h }, body: b ? JSON.stringify(b) : undefined });
    const sc = r.headers.get('set-cookie'); if (sc) cookie = sc.split(';')[0];
    const t = await r.text(); let j; try { j = JSON.parse(t); } catch { j = t; }
    return { s: r.status, j };
  };
  const ok = (c, m) => { console.log((c ? 'OK  ' : 'FALHA ') + m); if (!c) process.exitCode = 1; };
  ok((await call('POST', '/api/setup', { senha: '12345678' })).s === 200, 'setup');
  await call('POST', '/api/config', { empresa: { tipoId: 'cnpj', documento: '12.345.678/0001-90', razaoSocial: 'Loja Teste Ltda', local: 'Rua A, 1', cpfResponsavel: '52998224725' } });
  const rnd = () => Array.from({ length: 128 }, () => Math.random() * 0.2 - 0.1);
  const base = [rnd(), rnd(), rnd()];
  const cpfs = ['52998224725', '11144477735', '39053344705'];
  const ids = [];
  for (let i = 0; i < 3; i++) {
    const r = await call('POST', '/api/colaboradores', { nome: 'Colab ' + i, cpf: cpfs[i], pin: '123' + i, jornada: { 1: '08:00-12:00 13:00-17:00' } });
    ok(r.s === 200, 'cria colab ' + i); ids.push(r.j.id);
    const amostras = [0, 1, 2, 3, 4].map(() => base[i].map(v => v + Math.random() * 0.005));
    const f = await call('POST', `/api/colaboradores/${r.j.id}/rosto`, { descritores: amostras, consentimento: true });
    ok(f.s === 200, 'rosto ' + i + ' ' + JSON.stringify(f.j.erro || ''));
  }
  ok((await call('POST', '/api/colaboradores', { nome: 'X', cpf: '12345678900' })).s === 400, 'CPF inválido rejeitado');
  const tok = require(process.argv[2] + '/config.json').tokenRelogio;
  const H = { 'X-Relogio': tok };
  ok((await call('POST', '/api/relogio/identificar', { descritor: base[1] })).s === 403, 'sem token = 403');
  const id = await call('POST', '/api/relogio/identificar', { descritor: base[1].map(v => v + 0.003) }, H);
  ok(id.s === 200 && id.j.nome === 'Colab 1', 'identifica Colab 1');
  ok((await call('POST', '/api/relogio/identificar', { descritor: rnd() }, H)).s === 404, 'estranho não reconhecido');
  const foto = 'data:image/jpeg;base64,' + Buffer.from('fakejpeg').toString('base64');
  const rg = await call('POST', '/api/relogio/registrar', { ticket: id.j.ticket, foto }, H);
  ok(rg.s === 200 && rg.j.nsr && rg.j.qr.startsWith('data:image/png'), 'registra ' + JSON.stringify({ nsr: rg.j.nsr, hora: rg.j.hora }));
  ok((await call('POST', '/api/relogio/registrar', { ticket: id.j.ticket }, H)).s === 400, 'ticket não reutilizável');
  const id2 = await call('POST', '/api/relogio/identificar', { descritor: base[1] }, H);
  ok((await call('POST', '/api/relogio/registrar', { ticket: id2.j.ticket }, H)).s === 409, 'duplicada em 60s bloqueada');
  ok((await call('POST', '/api/relogio/pin', { id: ids[0], pin: '9999' }, H)).s === 401, 'PIN errado');
  const p = await call('POST', '/api/relogio/pin', { id: ids[0], pin: '1230' }, H);
  const rp = await call('POST', '/api/relogio/registrar', { ticket: p.j.ticket }, H);
  ok(rp.s === 200, 'registro por PIN');
  const comp = await call('GET', new URL(rg.j.link).pathname + new URL(rg.j.link).search);
  ok(comp.s === 200 && comp.j.includes('Comprovante de Registro de Ponto') && comp.j.includes(rg.j.hash), 'comprovante');
  ok((await call('GET', `/comprovante/${rg.j.nsr}?h=000000000000000000000000`)).s === 404, 'comprovante com hash errado = 404');
  // ajustes
  const hoje = rg.j.data;
  ok((await call('POST', '/api/ajustes', { tipo: 'inclusao', colaboradorId: ids[1], data: hoje, hora: '23:59', motivo: 'Esqueceu a saída' })).s === 200, 'inclusão');
  ok((await call('POST', '/api/ajustes', { tipo: 'desconsiderar', nsr: rp.j.nsr, motivo: 'Registro em duplicidade' })).s === 200, 'desconsiderar');
  const esp = await call('GET', `/api/espelho?colab=${ids[1]}&mes=${hoje.slice(0, 7)}`);
  const dia = esp.j.dias.find(d => d.data === hoje);
  ok(esp.s === 200 && dia.marcacoes.length === 2, 'espelho ' + JSON.stringify({ dia: dia.marcacoes.map(m => m.hora + m.origem), trab: dia.trabalhado, tot: esp.j.totais }));
  const marc = await call('GET', `/api/marcacoes?de=${hoje}&ate=${hoje}`);
  ok(marc.j.length === 3 && marc.j.some(m => m.desconsiderada), 'lista marcações');
  // AFD
  const afd = await call('GET', '/api/afd');
  const linhas = afd.j.split('\r\n').filter(Boolean);

  ok(linhas[0].length === 302 && linhas.filter(l => l[9] === '7').every(l => l.length === 137), 'tamanhos AFD (302/137)');
  ok((await call('GET', '/api/integridade')).j.ok, 'integridade');
  // banco de horas
  ok((await call('POST', '/api/ajustes', { tipo: 'banco', colaboradorId: ids[1], data: hoje, categoria: 'ajuste', horas: '01:00', motivo: 'Teste sem acordo' })).s === 400, 'banco exige participação');
  await call('POST', '/api/colaboradores', { id: ids[1], nome: 'Colab 1', cpf: cpfs[1], jornada: { 1: '08:00-12:00 13:00-17:00' }, banco: { participa: true, acordoEm: hoje } });
  const b0 = (await call('GET', '/api/banco/' + ids[1])).j;
  ok((await call('POST', '/api/ajustes', { tipo: 'banco', colaboradorId: ids[1], data: hoje, categoria: 'pagamento', horas: '02:00', motivo: 'Pagas na folha' })).s === 400, 'não paga sem crédito');
  await call('POST', '/api/ajustes', { tipo: 'banco', colaboradorId: ids[1], data: hoje, categoria: 'ajuste', horas: '20:00', motivo: 'Horas de teste' });
  const b0b = (await call('GET', '/api/banco/' + ids[1])).j;
  ok(b0b.saldoMin === b0.saldoMin + 1200, 'ajuste positivo');
  b0.saldoMin = b0b.saldoMin; b0.saldo = b0b.saldo;
  ok((await call('POST', '/api/ajustes', { tipo: 'banco', colaboradorId: ids[1], data: hoje, categoria: 'pagamento', horas: '02:00', motivo: 'Pagas na folha' })).s === 200, 'lançamento de pagamento');
  const b1 = (await call('GET', '/api/banco/' + ids[1])).j;
  ok(b1.saldoMin === b0.saldoMin - 120, 'pagamento reduz saldo (' + b0.saldo + ' -> ' + b1.saldo + ')');
  const seg = new Date(); seg.setDate(seg.getDate() - ((seg.getDay() + 6) % 7)); const dSeg = seg.toISOString().slice(0, 10);
  if (dSeg !== hoje) {
    ok((await call('POST', '/api/ajustes', { tipo: 'ocorrencia', colaboradorId: ids[1], data: dSeg, categoria: 'abono', motivo: 'Atestado médico' })).s === 200, 'abono');
    const b2 = (await call('GET', '/api/banco/' + ids[1])).j;
    ok(b2.saldoMin >= b1.saldoMin, 'abono não desconta do banco (' + b1.saldo + ' -> ' + b2.saldo + ')');
    ok((await call('POST', '/api/ajustes', { tipo: 'ocorrencia', colaboradorId: ids[1], data: dSeg, categoria: 'folga', motivo: 'Folga' })).s === 400, 'não duplica ocorrência no dia');
    ok((await call('POST', '/api/ajustes', { tipo: 'cancelaOcorrencia', colaboradorId: ids[1], data: dSeg, motivo: 'Lançado errado' })).s === 200, 'cancela ocorrência');
    ok((await call('POST', '/api/ajustes', { tipo: 'ocorrencia', colaboradorId: ids[1], data: dSeg, categoria: 'folga', motivo: 'Folga combinada' })).s === 200, 'folga compensatória');
  }
  const lista = (await call('GET', '/api/banco')).j;
  ok(lista.find(x => x.id === ids[1]).participa && !lista.find(x => x.id === ids[0]).participa, 'resumo do banco');
  const espB = (await call('GET', `/api/espelho?colab=${ids[1]}&mes=${hoje.slice(0, 7)}`)).j;
  ok(espB.banco && espB.banco.lancamentos.length === 2, 'espelho mostra banco (' + JSON.stringify(espB.banco && { ant: espB.banco.anterior, mes: espB.banco.mes, atual: espB.banco.atual }) + ')');
  // portal colaborador
  cookie = '';
  ok((await call('POST', '/api/meu/login', { cpf: '111.444.777-35', pin: '1231' })).s === 200, 'login colaborador');
  ok((await call('POST', '/api/meu/assinar', { mes: hoje.slice(0, 7), pin: '1231' })).s === 200, 'assina espelho');
  const me = await call('GET', '/api/meu/espelho?mes=' + hoje.slice(0, 7));
  ok(me.j.assinatura && me.j.assinatura.valida, 'assinatura válida');
  ok((await call('GET', '/api/marcacoes')).s === 401, 'colaborador não acessa painel');
  // adulteração detectada
  const fs = require('fs'), f = process.argv[2] + '/registros.jsonl';
  fs.writeFileSync(f, fs.readFileSync(f, 'utf8').replace('"Colab 1"', '"Colab 1"').replace(/("tipo":7,"dataHora":"\d{4}-\d{2}-\d{2}T)\d{2}/, '$100'));
  delete require.cache[require.resolve('./registros.js')];
  const r2 = require('./registros.js').criar({ DATA_DIR: process.argv[2] });
  console.log('após adulterar:', r2.integridade());
  srv.close(); process.exit();
});
