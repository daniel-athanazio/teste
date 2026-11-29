// Telas (Smart TVs, TV Boxes, monitores): pareamento por código, identificação e status online/offline.
const crypto = require('crypto');
const fs = require('fs');
const path = require('path');
const { sha256 } = require('./seguranca');

const OFFLINE_APOS = (Number(process.env.TELA_OFFLINE_SEG) || 75) * 1000; // a TV consulta o servidor a cada 20 s
const PAREAMENTO_EXPIRA = 15 * 60 * 1000;

module.exports = function createTelas({ DATA_DIR, config, saveConfig }) {
  const ARQ = path.join(DATA_DIR, 'telas.json');
  let telas = [];
  try { telas = JSON.parse(fs.readFileSync(ARQ, 'utf8')); } catch {}
  let sujo = false;
  const salvar = () => { fs.writeFileSync(ARQ + '.tmp', JSON.stringify(telas, null, 2)); fs.renameSync(ARQ + '.tmp', ARQ); sujo = false; };
  setInterval(() => { if (sujo) salvar(); }, 60 * 1000).unref();
  // grava o último contato ao desligar o servidor
  for (const sinal of ['SIGINT', 'SIGTERM']) process.once(sinal, () => { if (sujo) salvar(); process.exit(0); });

  config.alertas = Object.assign({ inicio: '00:00', fim: '23:59' }, config.alertas);

  // ----- pareamento -----
  const pendentes = new Map(); // id -> { codigo, segredo, criadoEm, ip, agente, token }
  setInterval(() => { const a = Date.now(); for (const [k, p] of pendentes) if (a - p.criadoEm > PAREAMENTO_EXPIRA) pendentes.delete(k); }, 60 * 1000).unref();

  function iniciarPareamento(req) {
    let codigo;
    do { codigo = String(crypto.randomInt(100000, 1000000)); } while ([...pendentes.values()].some(p => p.codigo === codigo));
    const id = crypto.randomUUID(), segredo = crypto.randomBytes(24).toString('base64url');
    pendentes.set(id, { codigo, segredo, criadoEm: Date.now(), ip: req.ip, agente: String(req.get('user-agent') || '').slice(0, 200) });
    return { id, codigo, segredo, expiraEm: PAREAMENTO_EXPIRA / 1000 };
  }

  function statusPareamento(id, segredo) {
    const p = pendentes.get(id);
    if (!p || p.segredo !== segredo) return { status: 'expirado' };
    if (!p.token) return { status: 'pendente' };
    pendentes.delete(id); // o token é entregue uma única vez
    return { status: 'aprovado', token: p.token, nome: p.nome };
  }

  function aprovar(codigo, nome, maxTelas) {
    codigo = String(codigo || '').replace(/\D/g, '');
    nome = String(nome || '').trim().slice(0, 60);
    if (!nome) throw new Error('Dê um nome para a tela (ex.: TV do caixa).');
    const entrada = [...pendentes.entries()].find(([, p]) => p.codigo === codigo && !p.token);
    if (!entrada) throw new Error('Código não encontrado ou expirado. Confira o número que aparece na TV.');
    if (telas.length >= maxTelas) throw new Error(`Sua licença permite até ${maxTelas} tela(s). Remova uma tela ou fale com o fornecedor.`);
    const [, p] = entrada;
    const token = crypto.randomBytes(32).toString('base64url');
    const tela = { id: crypto.randomUUID(), nome, tokenHash: sha256(token), criadoEm: Date.now(), ultimoContato: null,
                   ip: p.ip, agente: p.agente, exibindo: null, monitorar: true };
    telas.push(tela); salvar();
    p.token = token; p.nome = nome;
    return publica(tela);
  }

  // ----- autenticação e contato -----
  function autenticar(token) {
    if (!token) return null;
    const h = sha256(token);
    return telas.find(t => t.tokenHash === h) || null;
  }
  // telas além do limite da licença (ex.: licença reduzida) ficam bloqueadas
  const dentroDoLimite = (tela, maxTelas) => telas.indexOf(tela) < maxTelas;

  function registrarContato(tela, req, exibindo) {
    const primeira = !tela.ultimoContato;
    const voltou = !primeira && Date.now() - tela.ultimoContato > OFFLINE_APOS;
    tela.ultimoContato = Date.now();
    tela.ip = req.ip;
    tela.agente = String(req.get('user-agent') || '').slice(0, 200);
    if (exibindo !== undefined) tela.exibindo = String(exibindo).slice(0, 80) || null;
    if (voltou) console.log(`[telas] ${tela.nome} voltou a ficar online`);
    if (primeira || voltou) salvar(); else sujo = true;
  }

  // ----- status -----
  const paraMin = hhmm => { const [h, m] = String(hhmm).split(':').map(Number); return (h || 0) * 60 + (m || 0); };
  function dentroDoHorario(d = new Date()) {
    const a = paraMin(config.alertas.inicio), b = paraMin(config.alertas.fim), m = d.getHours() * 60 + d.getMinutes();
    return a <= b ? m >= a && m <= b : m >= a || m <= b; // janela que passa da meia-noite
  }
  const online = t => !!t.ultimoContato && Date.now() - t.ultimoContato < OFFLINE_APOS;
  function publica(t) {
    const { tokenHash, ...resto } = t;
    return { ...resto, online: online(t), nuncaConectou: !t.ultimoContato };
  }
  function lista() { return telas.map(publica); }
  function alertas() {
    if (!dentroDoHorario()) return [];
    return telas.filter(t => t.monitorar && !online(t))
      .map(t => ({ id: t.id, nome: t.nome, desde: t.ultimoContato, nuncaConectou: !t.ultimoContato }));
  }

  function atualizar(id, b) {
    const t = telas.find(x => x.id === id); if (!t) throw new Error('Tela não encontrada');
    if (b.nome !== undefined && String(b.nome).trim()) t.nome = String(b.nome).trim().slice(0, 60);
    if (b.monitorar !== undefined) t.monitorar = !!b.monitorar;
    salvar(); return publica(t);
  }
  function remover(id) { telas = telas.filter(t => t.id !== id); salvar(); }
  function setHorario(b) {
    const ok = s => /^([01]\d|2[0-3]):[0-5]\d$/.test(s);
    if (ok(b.inicio)) config.alertas.inicio = b.inicio;
    if (ok(b.fim)) config.alertas.fim = b.fim;
    saveConfig();
  }

  return { iniciarPareamento, statusPareamento, aprovar, autenticar, dentroDoLimite, registrarContato,
           lista, alertas, atualizar, remover, setHorario, ids: () => telas.map(t => t.id),
           nomes: () => telas.map(t => ({ id: t.id, nome: t.nome })), total: () => telas.length };
};
