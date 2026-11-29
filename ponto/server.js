// Ponto Eletrônico — servidor
// Relógio de ponto num tablet/celular com reconhecimento facial (ou PIN), comprovante,
// espelho de ponto, ajustes com justificativa e AFD (Portaria MTP 671/2021).
const express = require('express');
const QRCode = require('qrcode');
const crypto = require('crypto');
const fs = require('fs');
const os = require('os');
const path = require('path');
const http = require('http');
const https = require('https');
const seg = require('./seguranca');
const { criar: criarRegistros, partes } = require('./registros');
const { espelho, hhmm } = require('./jornada');
const banco = require('./banco');

const PORT = Number(process.env.PORT) || 8090;
const HTTPS_PORT = Number(process.env.HTTPS_PORT) || 8443;
const DATA_DIR = process.env.DATA_DIR || path.join(__dirname, 'data');
const FOTOS_DIR = path.join(DATA_DIR, 'fotos');
const CONFIG_FILE = path.join(DATA_DIR, 'config.json');
const COLAB_FILE = path.join(DATA_DIR, 'colaboradores.json');
const ASSIN_FILE = path.join(DATA_DIR, 'assinaturas.json');
fs.mkdirSync(FOTOS_DIR, { recursive: true });

function readJson(file, fallback) { try { return JSON.parse(fs.readFileSync(file, 'utf8')); } catch { return fallback; } }
function writeJson(file, data) { const tmp = file + '.tmp'; fs.writeFileSync(tmp, JSON.stringify(data, null, 2)); fs.renameSync(tmp, file); }

const config = readJson(CONFIG_FILE, {});
config.segredo ||= crypto.randomBytes(32).toString('hex');
config.tokenRelogio ||= crypto.randomBytes(18).toString('base64url');
config.empresa ||= {};
config.feriados ||= [];
config.limiarFace ||= 0.45;          // distância máxima aceita (menor = mais rigoroso)
config.retencaoFotosDias ||= 365;
config.prazoBancoMeses ||= 6;       // 6 meses (acordo individual) ou até 12 (acordo coletivo)
const saveConfig = () => writeJson(CONFIG_FILE, config);
saveConfig();

let colaboradores = readJson(COLAB_FILE, []);
const saveColab = () => writeJson(COLAB_FILE, colaboradores);
let assinaturas = readJson(ASSIN_FILE, []);

const reg = criarRegistros({ DATA_DIR });
const sessoes = seg.sessoes(config);

// ---------- utilidades ----------
const cpfValido = cpf => {
  cpf = String(cpf || '').replace(/\D/g, '');
  if (cpf.length !== 11 || /^(\d)\1+$/.test(cpf)) return false;
  for (const n of [9, 10]) {
    let s = 0; for (let i = 0; i < n; i++) s += Number(cpf[i]) * (n + 1 - i);
    if (((s * 10) % 11) % 10 !== Number(cpf[n])) return false;
  }
  return true;
};
const fmtCpf = c => String(c).replace(/^(\d{3})(\d{3})(\d{3})(\d{2})$/, '$1.$2.$3-$4');
const esc = s => String(s ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const distancia = (a, b) => { let s = 0; for (let i = 0; i < 128; i++) { const d = a[i] - b[i]; s += d * d; } return Math.sqrt(s); };
const descritorOk = d => Array.isArray(d) && d.length === 128 && d.every(Number.isFinite);
function lanIps() {
  return Object.values(os.networkInterfaces()).flat().filter(n => n && n.family === 'IPv4' && !n.internal).map(n => n.address);
}
const baseUrl = req => (config.urlPublica || `${req.protocol}://${req.get('host')}`).replace(/\/$/, '');
const publico = c => ({
  id: c.id, nome: c.nome, cpf: c.cpf, cargo: c.cargo, admissao: c.admissao, jornada: c.jornada, ativo: c.ativo,
  temRosto: !!(c.rostos && c.rostos.length), temPin: !!c.pinHash, consentimento: c.consentimento || null,
  banco: c.banco || { participa: false, acordoEm: '' },
});
const hashEspelho = e => seg.sha256(JSON.stringify(e.dias.map(d => [d.data, d.marcacoes.map(m => [m.hora, m.origem, !!m.desconsiderada]), d.saldo, d.ocorrencia?.categoria || ''])));
function ocorrencias(colabId) {
  const o = {};
  for (const a of reg.ajustes) if (a.tipo === 'ocorrencia' && a.colaboradorId === colabId) o[a.data] = a;
  for (const a of reg.ajustes) if (a.tipo === 'cancelaOcorrencia' && a.colaboradorId === colabId && o[a.data]?.id === a.ocorrenciaId) delete o[a.data];
  return o;
}
function espelhoBase(c, mes) {
  const marc = reg.efetivas(c.id, `${mes}-01`, `${mes}-31`);
  return espelho({ colaborador: c, marcacoes: marc, mes, hoje: partes().data, feriados: config.feriados, ocorrencias: ocorrencias(c.id) });
}
// Banco de horas: do primeiro mês com movimento até o mês atual
function calcBanco(c) {
  const atual = partes().data.slice(0, 7);
  const lancs = reg.ajustes.filter(a => a.tipo === 'banco' && a.colaboradorId === c.id);
  const primeiraMarc = reg.registros.find(r => r.tipo === 7 && r.colaboradorId === c.id);
  let ini = [c.admissao, c.banco?.acordoEm, primeiraMarc?.dataHora, ...lancs.map(l => l.data)].filter(Boolean).map(d => d.slice(0, 7)).sort()[0] || atual;
  if (ini < banco.mesMais(atual, -60)) ini = banco.mesMais(atual, -60);
  const meses = [];
  for (let m = ini; m <= atual; m = banco.mesMais(m, 1)) { const e = espelhoBase(c, m); meses.push({ mes: m, extras: e.extrasMin, debitos: e.debitosMin }); }
  return banco.calcular({ meses, lancamentos: lancs, prazoMeses: config.prazoBancoMeses, hoje: partes().data, participa: !!c.banco?.participa });
}
function calcEspelho(c, mes) {
  const e = espelhoBase(c, mes);
  e.hash = hashEspelho(e);
  const b = calcBanco(c), i = b.meses.findIndex(x => x.mes === mes);
  if (b.participa && i >= 0) e.banco = { anterior: i ? b.meses[i - 1].saldo : '00:00', mes: b.meses[i].saldoMes, lancamentos: b.meses[i].lancamentos, atual: b.meses[i].saldo };
  const a = assinaturas.filter(x => x.colaboradorId === c.id && x.mes === mes).pop();
  e.assinatura = a ? { em: a.em, valida: a.hash === e.hash, hash: a.hash } : null;
  e.empresa = config.empresa;
  return e;
}
function ultimaHoje(colabId) {
  const hoje = partes().data;
  const m = reg.efetivas(colabId, hoje, hoje).filter(x => !x.desconsiderada);
  return { quantidade: m.length, ultima: m.length ? m[m.length - 1].hora : null };
}

// ---------- app ----------
const app = express();
app.set('trust proxy', 'loopback');
app.disable('x-powered-by');
app.use(express.json({ limit: '2mb' }));
app.use((req, res, next) => { res.setHeader('X-Content-Type-Options', 'nosniff'); res.setHeader('Referrer-Policy', 'same-origin'); next(); });
app.get('/', (req, res) => res.redirect('/admin.html'));
app.use(express.static(path.join(__dirname, 'public')));
app.use('/vendor/face-api.js', express.static(path.join(__dirname, 'node_modules/@vladmandic/face-api/dist/face-api.js'), { maxAge: '7d' }));
app.use('/vendor/model', express.static(path.join(__dirname, 'node_modules/@vladmandic/face-api/model'), { maxAge: '7d' }));

const admin = (req, res, next) => sessoes.valida(req) ? next() : res.status(401).json({ erro: 'Faça login.' });
const relogio = (req, res, next) => seg.igual(req.get('X-Relogio'), config.tokenRelogio) ? next() : res.status(403).json({ erro: 'Relógio não autorizado. Abra o link de ativação gerado no painel.' });
const limLogin = seg.limite(8, 15 * 60 * 1000);

// ---------- login do administrador ----------
app.get('/api/sessao', (req, res) => res.json({ configurado: !!config.senhaHash, logado: sessoes.valida(req) }));
app.post('/api/setup', limLogin, (req, res) => {
  if (config.senhaHash) return res.status(400).json({ erro: 'Já configurado.' });
  const { senha } = req.body || {};
  if (!senha || String(senha).length < 8) return res.status(400).json({ erro: 'A senha precisa ter pelo menos 8 caracteres.' });
  config.senhaHash = seg.hashSenha(senha); saveConfig(); sessoes.criar(req, res); res.json({ ok: true });
});
app.post('/api/login', limLogin, (req, res) => {
  if (!seg.confereSenha(req.body?.senha, config.senhaHash)) return res.status(401).json({ erro: 'Senha incorreta.' });
  sessoes.criar(req, res); res.json({ ok: true });
});
app.post('/api/logout', (req, res) => { sessoes.encerrar(req, res); res.json({ ok: true }); });
app.post('/api/senha', admin, (req, res) => {
  const { atual, nova } = req.body || {};
  if (!seg.confereSenha(atual, config.senhaHash)) return res.status(400).json({ erro: 'Senha atual incorreta.' });
  if (!nova || nova.length < 8) return res.status(400).json({ erro: 'A nova senha precisa ter pelo menos 8 caracteres.' });
  config.senhaHash = seg.hashSenha(nova); config.versaoSessao = (config.versaoSessao || 0) + 1; saveConfig();
  sessoes.criar(req, res); res.json({ ok: true });
});

// ---------- empresa e configurações ----------
app.get('/api/config', admin, (req, res) => res.json({
  empresa: config.empresa, feriados: config.feriados, limiarFace: config.limiarFace,
  retencaoFotosDias: config.retencaoFotosDias, urlPublica: config.urlPublica || '', prazoBancoMeses: config.prazoBancoMeses,
}));
app.post('/api/config', admin, (req, res) => {
  const b = req.body || {};
  if (b.empresa) {
    const e = b.empresa;
    config.empresa = {
      tipoId: e.tipoId === 'cpf' ? 'cpf' : 'cnpj', documento: String(e.documento || '').replace(/\D/g, ''),
      razaoSocial: String(e.razaoSocial || '').slice(0, 150), cno: String(e.cno || '').replace(/\D/g, ''),
      local: String(e.local || '').slice(0, 200), cpfResponsavel: String(e.cpfResponsavel || '').replace(/\D/g, ''),
      registroInpi: String(e.registroInpi || '').slice(0, 17),
      desenvolvedorTipoId: e.desenvolvedorTipoId === 'cpf' ? 'cpf' : 'cnpj',
      desenvolvedorDocumento: String(e.desenvolvedorDocumento || '').replace(/\D/g, ''),
    };
  }
  if (Array.isArray(b.feriados)) config.feriados = b.feriados.filter(f => /^\d{4}-\d{2}-\d{2}$/.test(f.data)).map(f => ({ data: f.data, nome: String(f.nome || 'Feriado').slice(0, 60) }));
  if (b.limiarFace) config.limiarFace = Math.min(0.6, Math.max(0.3, Number(b.limiarFace)));
  if (b.retencaoFotosDias) config.retencaoFotosDias = Math.max(30, Number(b.retencaoFotosDias) | 0);
  if (b.prazoBancoMeses) config.prazoBancoMeses = Math.min(12, Math.max(1, Number(b.prazoBancoMeses) | 0));
  if (b.urlPublica !== undefined) config.urlPublica = String(b.urlPublica).trim();
  saveConfig(); res.json({ ok: true });
});

// ---------- colaboradores ----------
app.get('/api/colaboradores', admin, (req, res) => res.json(colaboradores.map(publico)));
app.post('/api/colaboradores', admin, (req, res) => {
  const b = req.body || {};
  const cpf = String(b.cpf || '').replace(/\D/g, '');
  if (!String(b.nome || '').trim()) return res.status(400).json({ erro: 'Informe o nome.' });
  if (!cpfValido(cpf)) return res.status(400).json({ erro: 'CPF inválido.' });
  if (colaboradores.some(c => c.cpf === cpf && c.id !== b.id && c.ativo)) return res.status(400).json({ erro: 'Já existe um colaborador ativo com esse CPF.' });
  if (b.pin && !/^\d{4,6}$/.test(b.pin)) return res.status(400).json({ erro: 'O PIN deve ter de 4 a 6 números.' });
  let c = colaboradores.find(x => x.id === b.id);
  const novo = !c;
  const mudouIdent = c && (c.nome !== b.nome.trim() || c.cpf !== cpf);
  if (novo) { c = { id: crypto.randomBytes(5).toString('hex'), ativo: true, rostos: [] }; colaboradores.push(c); }
  Object.assign(c, {
    nome: b.nome.trim().slice(0, 52), cpf, cargo: String(b.cargo || '').slice(0, 60), admissao: b.admissao || '',
    jornada: Object.fromEntries([0, 1, 2, 3, 4, 5, 6].map(d => [d, String(b.jornada?.[d] || '').trim()])),
    banco: { participa: !!b.banco?.participa, acordoEm: /^\d{4}-\d{2}-\d{2}$/.test(b.banco?.acordoEm || '') ? b.banco.acordoEm : '' },
  });
  if (b.pin) c.pinHash = seg.hashSenha(b.pin);
  saveColab();
  if (novo || mudouIdent) reg.eventoEmpregado({ operacao: novo ? 'I' : 'A', colaborador: c, cpfResponsavel: config.empresa.cpfResponsavel });
  res.json(publico(c));
});
app.post('/api/colaboradores/:id/desligar', admin, (req, res) => {
  const c = colaboradores.find(x => x.id === req.params.id);
  if (!c || !c.ativo) return res.status(404).json({ erro: 'Colaborador não encontrado.' });
  c.ativo = false; c.rostos = []; c.desligadoEm = new Date().toISOString(); saveColab(); // apaga a biometria (LGPD)
  reg.eventoEmpregado({ operacao: 'E', colaborador: c, cpfResponsavel: config.empresa.cpfResponsavel });
  res.json({ ok: true });
});
app.post('/api/colaboradores/:id/rosto', admin, (req, res) => {
  const c = colaboradores.find(x => x.id === req.params.id && x.ativo);
  const { descritores, consentimento } = req.body || {};
  if (!c) return res.status(404).json({ erro: 'Colaborador não encontrado.' });
  if (!consentimento) return res.status(400).json({ erro: 'É preciso o termo de consentimento assinado pelo colaborador (LGPD, art. 11).' });
  if (!Array.isArray(descritores) || descritores.length < 3 || !descritores.every(descritorOk)) return res.status(400).json({ erro: 'Captura incompleta. Tente de novo.' });
  // Não deixa cadastrar um rosto muito parecido com o de outra pessoa
  for (const o of colaboradores) {
    if (o.id === c.id || !o.ativo || !o.rostos?.length) continue;
    const d = Math.min(...o.rostos.flatMap(r => descritores.map(x => distancia(r, x))));
    if (d < config.limiarFace) return res.status(400).json({ erro: `Esse rosto ficou parecido demais com o de ${o.nome}. Refaça a captura com boa iluminação.` });
  }
  c.rostos = descritores.slice(0, 10).map(d => d.map(v => Number(v.toFixed(5))));
  c.consentimento = { em: new Date().toISOString(), por: 'admin' };
  saveColab(); res.json(publico(c));
});
app.delete('/api/colaboradores/:id/rosto', admin, (req, res) => {
  const c = colaboradores.find(x => x.id === req.params.id);
  if (!c) return res.status(404).json({ erro: 'Colaborador não encontrado.' });
  c.rostos = []; c.consentimento = null; saveColab(); res.json({ ok: true });
});

// ---------- relógio de ponto (tablet/celular) ----------
const tickets = new Map(); // ticket -> { colabId, metodo, distancia, exp }
const novoTicket = t => { const id = crypto.randomBytes(16).toString('hex'); tickets.set(id, { ...t, exp: Date.now() + 30000 }); return id; };
setInterval(() => { const a = Date.now(); for (const [k, t] of tickets) if (t.exp < a) tickets.delete(k); }, 30000).unref();
const errosPin = new Map(); // colabId -> [timestamps]

app.get('/api/relogio/info', relogio, (req, res) => res.json({
  empresa: config.empresa.razaoSocial || '', agora: Date.now(),
  colaboradores: colaboradores.filter(c => c.ativo).map(c => ({ id: c.id, nome: c.nome, temPin: !!c.pinHash })),
}));
app.post('/api/relogio/identificar', relogio, seg.limite(120, 60000), (req, res) => {
  const desc = req.body?.descritor;
  if (!descritorOk(desc)) return res.status(400).json({ erro: 'Leitura inválida.' });
  let melhor = null, d1 = Infinity, d2 = Infinity;
  for (const c of colaboradores) {
    if (!c.ativo || !c.rostos?.length) continue;
    const d = Math.min(...c.rostos.map(r => distancia(r, desc)));
    if (d < d1) { d2 = d1; d1 = d; melhor = c; } else if (d < d2) d2 = d;
  }
  // exige semelhança alta e que não haja dúvida entre duas pessoas
  if (!melhor || d1 > config.limiarFace || d2 - d1 < 0.06) return res.status(404).json({ erro: 'Rosto não reconhecido.' });
  res.json({ ticket: novoTicket({ colabId: melhor.id, metodo: 'face', distancia: d1 }), nome: melhor.nome, ...ultimaHoje(melhor.id) });
});
app.post('/api/relogio/pin', relogio, (req, res) => {
  const { id, pin } = req.body || {};
  const c = colaboradores.find(x => x.id === id && x.ativo);
  if (!c || !c.pinHash) return res.status(404).json({ erro: 'Colaborador sem PIN cadastrado.' });
  const agora = Date.now(), erros = (errosPin.get(id) || []).filter(t => agora - t < 15 * 60000);
  if (erros.length >= 5) return res.status(429).json({ erro: 'PIN bloqueado por 15 minutos após 5 tentativas erradas.' });
  if (!seg.confereSenha(pin, c.pinHash)) { erros.push(agora); errosPin.set(id, erros); return res.status(401).json({ erro: 'PIN incorreto.' }); }
  errosPin.delete(id);
  res.json({ ticket: novoTicket({ colabId: c.id, metodo: 'pin' }), nome: c.nome, ...ultimaHoje(c.id) });
});
app.post('/api/relogio/registrar', relogio, async (req, res) => {
  const t = tickets.get(req.body?.ticket);
  tickets.delete(req.body?.ticket);
  if (!t || t.exp < Date.now()) return res.status(400).json({ erro: 'Tempo esgotado. Tente de novo.' });
  const c = colaboradores.find(x => x.id === t.colabId && x.ativo);
  if (!c) return res.status(404).json({ erro: 'Colaborador não encontrado.' });
  const ultimo = [...reg.registros].reverse().find(r => r.tipo === 7 && r.colaboradorId === c.id);
  if (ultimo && Date.now() - ultimo.ts < 60000) return res.status(409).json({ erro: `${c.nome}, seu ponto já foi registrado às ${ultimo.dataHora.slice(11, 16)}.` });
  const r = reg.marcar({ colaborador: c, metodo: t.metodo, distancia: t.distancia });
  const foto = String(req.body?.foto || '');
  const m = foto.match(/^data:image\/jpeg;base64,([A-Za-z0-9+/=]+)$/);
  if (m) fs.writeFile(path.join(FOTOS_DIR, `${r.nsr}.jpg`), Buffer.from(m[1], 'base64'), () => {});
  const link = `${baseUrl(req)}/comprovante/${r.nsr}?h=${r.hash.slice(0, 24)}`;
  res.json({
    nsr: r.nsr, nome: c.nome, data: r.dataHora.slice(0, 10), hora: r.dataHora.slice(11, 16), hash: r.hash, link,
    qr: await QRCode.toDataURL(link, { margin: 1, width: 240 }),
  });
});

// ---------- comprovante de registro de ponto (Portaria 671) ----------
function paginaComprovante(r) {
  const e = config.empresa;
  const [a, mo, d] = r.dataHora.slice(0, 10).split('-');
  return `<!DOCTYPE html><html lang="pt-BR"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Comprovante de Registro de Ponto</title><style>
body{font:15px/1.5 system-ui,Arial,sans-serif;background:#f4f5f7;color:#111;margin:0;padding:16px}
.c{max-width:420px;margin:0 auto;background:#fff;border:1px solid #ddd;border-radius:10px;padding:18px}
h1{font-size:17px;text-align:center;margin:0 0 12px}dt{color:#555;font-size:13px;margin-top:8px}dd{margin:0;font-weight:600}
.h{word-break:break-all;font-family:monospace;font-size:12px;font-weight:400}.hora{font-size:28px}
button{margin-top:16px;width:100%;padding:12px;border:0;border-radius:8px;background:#2563eb;color:#fff;font:inherit}
@media print{body{background:#fff}button{display:none}.c{border:0}}</style></head><body><div class="c">
<h1>Comprovante de Registro de Ponto do Trabalhador</h1><dl>
<dt>Empregador</dt><dd>${esc(e.razaoSocial || '—')}</dd>
<dt>${e.tipoId === 'cpf' ? 'CPF' : 'CNPJ'}${e.cno ? ' / CNO-CAEPF' : ''}</dt><dd>${esc(e.documento || '—')}${e.cno ? ' / ' + esc(e.cno) : ''}</dd>
<dt>Local da prestação de serviço</dt><dd>${esc(e.local || '—')}</dd>
<dt>Trabalhador</dt><dd>${esc(r.nome)}</dd><dt>CPF</dt><dd>${esc(fmtCpf(r.cpf))}</dd>
<dt>Data e horário da marcação</dt><dd class="hora">${d}/${mo}/${a} ${r.dataHora.slice(11, 16)}</dd>
<dt>NSR</dt><dd>${String(r.nsr).padStart(9, '0')}</dd>
<dt>Código hash (SHA-256)</dt><dd class="h">${r.hash}</dd>
<dt>REP-P${e.registroInpi ? ' — registro INPI' : ''}</dt><dd>${esc(e.registroInpi || 'Programa de tratamento de registro de ponto')}</dd>
</dl><button onclick="print()">Salvar em PDF / imprimir</button></div></body></html>`;
}
app.get('/comprovante/:nsr', (req, res) => {
  const r = reg.registros.find(x => x.tipo === 7 && x.nsr === Number(req.params.nsr));
  const h = String(req.query.h || '');
  if (!r || h.length < 24 || !seg.igual(r.hash.slice(0, h.length), h)) return res.status(404).send('Comprovante não encontrado.');
  res.type('html').send(paginaComprovante(r));
});

// ---------- painel: marcações, ajustes, espelho, AFD ----------
app.get('/api/hoje', admin, (req, res) => res.json(colaboradores.filter(c => c.ativo).map(c => {
  const u = ultimaHoje(c.id);
  return { id: c.id, nome: c.nome, ...u, presente: u.quantidade % 2 === 1 };
})));
app.get('/api/marcacoes', admin, (req, res) => {
  const { de = '0000', ate = '9999', colab } = req.query;
  const desc = new Map(reg.ajustes.filter(a => a.tipo === 'desconsiderar').map(a => [a.nsr, a]));
  const lista = reg.registros.filter(r => r.tipo === 7 && r.dataHora.slice(0, 10) >= de && r.dataHora.slice(0, 10) <= ate && (!colab || r.colaboradorId === colab))
    .map(r => ({ nsr: r.nsr, nome: r.nome, colaboradorId: r.colaboradorId, data: r.dataHora.slice(0, 10), hora: r.dataHora.slice(11, 16), metodo: r.metodo, distancia: r.distancia, hash: r.hash, foto: fs.existsSync(path.join(FOTOS_DIR, `${r.nsr}.jpg`)), desconsiderada: desc.get(r.nsr)?.motivo || null }));
  const inclusoes = reg.ajustes.filter(a => a.tipo === 'inclusao' && a.data >= de && a.data <= ate && (!colab || a.colaboradorId === colab))
    .map(a => ({ ajusteId: a.id, nome: colaboradores.find(c => c.id === a.colaboradorId)?.nome, colaboradorId: a.colaboradorId, data: a.data, hora: a.hora, inclusao: a.motivo }));
  res.json([...lista, ...inclusoes].sort((x, y) => (y.data + y.hora).localeCompare(x.data + x.hora)));
});
app.get('/api/foto/:nsr', admin, (req, res) => {
  const f = path.join(FOTOS_DIR, `${Number(req.params.nsr)}.jpg`);
  fs.existsSync(f) ? res.sendFile(f) : res.status(404).end();
});
app.post('/api/ajustes', admin, (req, res) => {
  const b = req.body || {};
  const motivo = String(b.motivo || '').trim();
  if (motivo.length < 5) return res.status(400).json({ erro: 'Informe a justificativa do ajuste.' });
  if (b.tipo === 'desconsiderar') {
    const r = reg.registros.find(x => x.tipo === 7 && x.nsr === Number(b.nsr));
    if (!r) return res.status(404).json({ erro: 'Marcação não encontrada.' });
    if (reg.ajustes.some(a => a.tipo === 'desconsiderar' && a.nsr === r.nsr)) return res.status(400).json({ erro: 'Essa marcação já foi desconsiderada.' });
    return res.json(reg.ajustar({ tipo: 'desconsiderar', nsr: r.nsr, colaboradorId: r.colaboradorId, motivo }));
  }
  if (b.tipo === 'inclusao') {
    if (!colaboradores.some(c => c.id === b.colaboradorId)) return res.status(404).json({ erro: 'Colaborador não encontrado.' });
    if (!/^\d{4}-\d{2}-\d{2}$/.test(b.data) || !/^\d{2}:\d{2}$/.test(b.hora)) return res.status(400).json({ erro: 'Data ou hora inválida.' });
    return res.json(reg.ajustar({ tipo: 'inclusao', colaboradorId: b.colaboradorId, data: b.data, hora: b.hora, motivo }));
  }
  if (b.tipo === 'ocorrencia') {
    if (!colaboradores.some(c => c.id === b.colaboradorId)) return res.status(404).json({ erro: 'Colaborador não encontrado.' });
    if (!/^\d{4}-\d{2}-\d{2}$/.test(b.data) || !['folga', 'abono'].includes(b.categoria)) return res.status(400).json({ erro: 'Informe a data e o tipo (folga ou abono).' });
    const c = colaboradores.find(x => x.id === b.colaboradorId);
    if (b.categoria === 'folga' && !c.banco?.participa) return res.status(400).json({ erro: `${c.nome} não participa do banco de horas.` });
    if (ocorrencias(c.id)[b.data]) return res.status(400).json({ erro: 'Já existe uma folga ou abono nesse dia. Cancele antes.' });
    return res.json(reg.ajustar({ tipo: 'ocorrencia', colaboradorId: c.id, data: b.data, categoria: b.categoria, motivo }));
  }
  if (b.tipo === 'cancelaOcorrencia') {
    const o = ocorrencias(b.colaboradorId)[b.data];
    if (!o) return res.status(404).json({ erro: 'Não há folga ou abono nesse dia.' });
    return res.json(reg.ajustar({ tipo: 'cancelaOcorrencia', colaboradorId: b.colaboradorId, data: b.data, ocorrenciaId: o.id, motivo }));
  }
  if (b.tipo === 'banco') {
    const c = colaboradores.find(x => x.id === b.colaboradorId);
    if (!c) return res.status(404).json({ erro: 'Colaborador não encontrado.' });
    if (!c.banco?.participa) return res.status(400).json({ erro: `${c.nome} não participa do banco de horas.` });
    const m = String(b.horas || '').match(/^(-?)(\d{1,3}):([0-5]\d)$/);
    if (!m || !/^\d{4}-\d{2}-\d{2}$/.test(b.data) || !['pagamento', 'saldoInicial', 'ajuste'].includes(b.categoria)) return res.status(400).json({ erro: 'Informe data, tipo e horas no formato HH:MM.' });
    let minutos = (Number(m[2]) * 60 + Number(m[3])) * (m[1] ? -1 : 1);
    if (!minutos) return res.status(400).json({ erro: 'Informe as horas.' });
    if (b.categoria === 'pagamento') {
      minutos = -Math.abs(minutos);
      const atual = calcBanco(c), disponivel = (atual.creditoMin || 0) + (atual.vencidosMin || 0);
      if (-minutos > disponivel) return res.status(400).json({ erro: `Só há ${hhmm(disponivel)} de crédito para pagar.` });
    }
    return res.json(reg.ajustar({ tipo: 'banco', colaboradorId: c.id, data: b.data, categoria: b.categoria, minutos, motivo }));
  }
  res.status(400).json({ erro: 'Tipo de ajuste inválido.' });
});
app.get('/api/espelho', admin, (req, res) => {
  const c = colaboradores.find(x => x.id === req.query.colab);
  if (!c || !/^\d{4}-\d{2}$/.test(req.query.mes || '')) return res.status(400).json({ erro: 'Escolha colaborador e mês.' });
  res.json(calcEspelho(c, req.query.mes));
});
app.get('/api/banco', admin, (req, res) => res.json(colaboradores.filter(c => c.ativo).map(c => {
  const b = calcBanco(c);
  return { id: c.id, nome: c.nome, participa: b.participa, saldo: b.saldo, saldoMin: b.saldoMin, vencidos: b.vencidos, vencidosMin: b.vencidosMin, vencendo: b.vencendo };
})));
app.get('/api/banco/:id', admin, (req, res) => {
  const c = colaboradores.find(x => x.id === req.params.id);
  if (!c) return res.status(404).json({ erro: 'Colaborador não encontrado.' });
  res.json({ nome: c.nome, ...calcBanco(c), ocorrencias: Object.values(ocorrencias(c.id)).sort((a, b) => b.data.localeCompare(a.data)) });
});
app.get('/api/afd', admin, (req, res) => {
  const { de, ate } = req.query;
  const nome = `AFD${String(config.empresa.registroInpi || '').replace(/\D/g, '').padStart(17, '0')}${String(config.empresa.documento || '').padStart(14, '0')}_REP_P.txt`;
  res.setHeader('Content-Disposition', `attachment; filename="${nome}"`);
  res.type('text/plain; charset=iso-8859-1').send(reg.afd({ empresa: config.empresa, de, ate }));
});
app.get('/api/integridade', admin, (req, res) => res.json(reg.integridade()));
app.get('/api/relogio/link', admin, async (req, res) => {
  // A câmera do tablet só funciona em https: aponta para a porta HTTPS quando não há endereço público
  const base = config.urlPublica || req.protocol === 'https' ? baseUrl(req) : `https://${req.hostname}:${HTTPS_PORT}`;
  const url = `${base}/relogio.html#k=${config.tokenRelogio}`;
  res.json({ url, qr: await QRCode.toDataURL(url, { margin: 1, width: 260 }) });
});
app.post('/api/relogio/novo-token', admin, (req, res) => { config.tokenRelogio = crypto.randomBytes(18).toString('base64url'); saveConfig(); res.json({ ok: true }); });

// ---------- portal do colaborador ("Meu ponto") ----------
const hmac = s => crypto.createHmac('sha256', config.segredo).update('colab:' + s).digest('base64url');
const sessaoColab = req => {
  const c = seg.lerCookie(req, 'colab'); if (!c) return null;
  const [v, h] = c.split('.'); if (!v || !h || !seg.igual(hmac(v), h)) return null;
  try { const p = JSON.parse(Buffer.from(v, 'base64url')); return p.exp > Date.now() ? colaboradores.find(x => x.id === p.id) : null; } catch { return null; }
};
const colab = (req, res, next) => { const c = sessaoColab(req); if (!c) return res.status(401).json({ erro: 'Entre com CPF e PIN.' }); req.colab = c; next(); };
app.post('/api/meu/login', limLogin, (req, res) => {
  const cpf = String(req.body?.cpf || '').replace(/\D/g, '');
  const c = colaboradores.find(x => x.cpf === cpf && x.pinHash);
  if (!c || !seg.confereSenha(req.body?.pin, c.pinHash)) return res.status(401).json({ erro: 'CPF ou PIN incorreto.' });
  const v = Buffer.from(JSON.stringify({ id: c.id, exp: Date.now() + 30 * 60000 })).toString('base64url');
  seg.setCookie(req, res, 'colab', `${v}.${hmac(v)}`, 1800);
  res.json({ nome: c.nome });
});
app.post('/api/meu/sair', (req, res) => { seg.setCookie(req, res, 'colab', '', 0); res.json({ ok: true }); });
app.get('/api/meu/espelho', colab, (req, res) => {
  const mes = /^\d{4}-\d{2}$/.test(req.query.mes || '') ? req.query.mes : partes().data.slice(0, 7);
  res.json(calcEspelho(req.colab, mes));
});
app.get('/api/meu/banco', colab, (req, res) => res.json(calcBanco(req.colab)));
app.get('/api/meu/comprovantes', colab, (req, res) => res.json(reg.registros.filter(r => r.tipo === 7 && r.colaboradorId === req.colab.id).slice(-100).reverse()
  .map(r => ({ nsr: r.nsr, data: r.dataHora.slice(0, 10), hora: r.dataHora.slice(11, 16), link: `/comprovante/${r.nsr}?h=${r.hash.slice(0, 24)}` }))));
app.post('/api/meu/assinar', colab, (req, res) => {
  const mes = req.body?.mes;
  if (!/^\d{4}-\d{2}$/.test(mes || '')) return res.status(400).json({ erro: 'Mês inválido.' });
  if (!seg.confereSenha(req.body?.pin, req.colab.pinHash)) return res.status(401).json({ erro: 'PIN incorreto.' });
  const e = calcEspelho(req.colab, mes);
  assinaturas.push({ colaboradorId: req.colab.id, mes, hash: e.hash, em: new Date().toISOString(), ip: req.ip });
  writeJson(ASSIN_FILE, assinaturas);
  res.json({ ok: true });
});

// ---------- limpeza das fotos antigas (LGPD: guardar só pelo tempo necessário) ----------
function limparFotos() {
  const limite = Date.now() - config.retencaoFotosDias * 86400000;
  for (const f of fs.readdirSync(FOTOS_DIR)) {
    const p = path.join(FOTOS_DIR, f);
    try { if (fs.statSync(p).mtimeMs < limite) fs.unlinkSync(p); } catch {}
  }
}
limparFotos(); setInterval(limparFotos, 86400000).unref();

// ---------- inicialização (HTTP + HTTPS, a câmera do tablet exige HTTPS) ----------
async function certificado() {
  const kf = path.join(DATA_DIR, 'tls-key.pem'), cf = path.join(DATA_DIR, 'tls-cert.pem');
  if (fs.existsSync(kf) && fs.existsSync(cf)) return { key: fs.readFileSync(kf), cert: fs.readFileSync(cf) };
  const selfsigned = require('selfsigned');
  const ips = ['127.0.0.1', ...lanIps()];
  const p = await selfsigned.generate([{ name: 'commonName', value: 'ponto.local' }], {
    keySize: 2048, algorithm: 'sha256', notAfterDate: new Date(Date.now() + 10 * 365 * 86400000),
    extensions: [{ name: 'subjectAltName', altNames: [{ type: 2, value: 'localhost' }, ...ips.map(ip => ({ type: 7, ip }))] }],
  });
  fs.writeFileSync(kf, p.private); fs.writeFileSync(cf, p.cert);
  return { key: p.private, cert: p.cert };
}

if (require.main === module) {
  http.createServer(app).listen(PORT, () => {
    console.log(`\nPonto Eletrônico\n  Painel:  http://localhost:${PORT}`);
    for (const ip of lanIps()) console.log(`  Rede:    http://${ip}:${PORT}   (tablet: https://${ip}:${HTTPS_PORT})`);
  });
  if (process.env.HTTPS !== '0') {
    certificado().then(o => https.createServer(o, app).listen(HTTPS_PORT, () => console.log(`  HTTPS:   https://localhost:${HTTPS_PORT}\n`)))
      .catch(e => console.error('HTTPS desativado:', e.message));
  }
}
module.exports = { app, reg };
