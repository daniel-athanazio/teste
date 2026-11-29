// Servidor de Licenças do Painel de Anúncios
// Roda no SEU servidor (o do fornecedor). Emite chaves, ativa e renova licenças
// assinadas digitalmente (Ed25519). O app do cliente só aceita licenças assinadas por este servidor.
const express = require('express');
const crypto = require('crypto');
const fs = require('fs');
const path = require('path');

const PORT = Number(process.env.PORT) || 9090;
const DATA_DIR = process.env.DATA_DIR || path.join(__dirname, 'data');
const URL_PUBLICA = (process.env.PUBLIC_URL || `http://localhost:${PORT}`).replace(/\/$/, '');
const CARENCIA_DIAS = Number(process.env.CARENCIA_DIAS) || 7; // quanto tempo o app funciona sem conseguir renovar
const DIA = 24 * 3600 * 1000;

fs.mkdirSync(DATA_DIR, { recursive: true });
const F = {
  chaves: path.join(DATA_DIR, 'chaves.json'),
  config: path.join(DATA_DIR, 'config.json'),
  privada: path.join(DATA_DIR, 'chave-privada.pem'),
  publica: path.join(DATA_DIR, 'chave-publica.pem'),
};
const ler = (f, d) => { try { return JSON.parse(fs.readFileSync(f, 'utf8')); } catch { return d; } };
const gravar = (f, d) => { fs.writeFileSync(f + '.tmp', JSON.stringify(d, null, 2)); fs.renameSync(f + '.tmp', f); };

// ---------- par de chaves de assinatura (gerado uma única vez) ----------
if (!fs.existsSync(F.privada)) {
  const { privateKey, publicKey } = crypto.generateKeyPairSync('ed25519');
  fs.writeFileSync(F.privada, privateKey.export({ type: 'pkcs8', format: 'pem' }), { mode: 0o600 });
  fs.writeFileSync(F.publica, publicKey.export({ type: 'spki', format: 'pem' }));
  console.log('Novo par de chaves de assinatura criado em', DATA_DIR, '— FAÇA BACKUP de chave-privada.pem!');
}
const chavePrivada = crypto.createPrivateKey(fs.readFileSync(F.privada));
const chavePublicaPem = fs.readFileSync(F.publica, 'utf8');

const config = ler(F.config, {});
if (!config.segredo) { config.segredo = crypto.randomBytes(32).toString('hex'); gravar(F.config, config); }
let chaves = ler(F.chaves, []);
const salvarChaves = () => gravar(F.chaves, chaves);

// ---------- utilidades ----------
const ALFABETO = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789'; // sem 0/O/1/I
function novaChave() {
  const b = crypto.randomBytes(16);
  const s = Array.from(b, x => ALFABETO[x % ALFABETO.length]).join('');
  return 'PA-' + s.match(/.{4}/g).join('-');
}
const normalizar = c => String(c || '').toUpperCase().replace(/[^A-Z0-9]/g, '');
const acharChave = c => chaves.find(k => normalizar(k.chave) === normalizar(c));
const monitor = require('./monitor')({ DATA_DIR, config, salvarConfig: () => gravar(F.config, config), chaves: () => chaves, acharChave });
const fimDoDia = d => new Date(d + 'T23:59:59').getTime();

function assinar(payload) {
  const dados = Buffer.from(JSON.stringify(payload));
  return { licenca: dados.toString('base64'), assinatura: crypto.sign(null, dados, chavePrivada).toString('base64') };
}

function hashSenha(senha, sal = crypto.randomBytes(16).toString('hex')) {
  return sal + ':' + crypto.scryptSync(senha, sal, 64).toString('hex');
}
function confereSenha(senha, h) {
  if (!h) return false;
  const [sal, hash] = h.split(':');
  const a = Buffer.from(hash, 'hex'), b = crypto.scryptSync(String(senha), sal, 64);
  return a.length === b.length && crypto.timingSafeEqual(a, b);
}

// limite simples de tentativas por IP
const tentativas = new Map();
function limite(max, janelaMs) {
  return (req, res, next) => {
    const k = req.path + '|' + req.ip, agora = Date.now();
    const t = (tentativas.get(k) || []).filter(x => agora - x < janelaMs);
    if (t.length >= max) return res.status(429).json({ erro: 'Muitas tentativas. Aguarde alguns minutos.' });
    t.push(agora); tentativas.set(k, t); next();
  };
}

// sessão do administrador (cookie assinado)
function cookie(req, nome) {
  const m = (req.headers.cookie || '').match(new RegExp('(?:^|; )' + nome + '=([^;]*)'));
  return m ? decodeURIComponent(m[1]) : null;
}
const hmac = s => crypto.createHmac('sha256', config.segredo).update(s).digest('base64url');
function criarSessao(res, req) {
  const v = Buffer.from(JSON.stringify({ exp: Date.now() + 12 * 3600 * 1000, v: config.versaoSessao || 0 })).toString('base64url');
  res.setHeader('Set-Cookie', `sessao_lic=${v}.${hmac(v)}; HttpOnly; SameSite=Strict; Path=/; Max-Age=43200${req.secure ? '; Secure' : ''}`);
}
function sessaoValida(req) {
  const c = cookie(req, 'sessao_lic'); if (!c) return false;
  const [v, h] = c.split('.');
  if (!v || !h || hmac(v) !== h) return false;
  try { const p = JSON.parse(Buffer.from(v, 'base64url')); return p.exp > Date.now() && p.v === (config.versaoSessao || 0); } catch { return false; }
}
const admin = (req, res, next) => sessaoValida(req) ? next() : res.status(401).json({ erro: 'Faça login' });

// ---------- app ----------
const app = express();
if (process.env.TRUST_PROXY) app.set('trust proxy', 1);
app.use(express.json({ limit: '50kb' }));
app.use((req, res, next) => {
  res.set({ 'X-Content-Type-Options': 'nosniff', 'X-Frame-Options': 'DENY', 'Referrer-Policy': 'no-referrer' });
  next();
});
app.use(express.static(path.join(__dirname, 'public')));

// ===== API pública usada pelo app do cliente =====
function emitir(req, res, ativando) {
  const { chave, instalacao, nome, versao } = req.body || {};
  const k = acharChave(chave);
  const negar = (status, erro) => res.status(status).json({ erro, revogada: true });
  if (!k) return negar(404, 'Chave de licença inválida.');
  if (!k.ativa) return negar(403, 'Esta licença foi bloqueada. Contate o fornecedor.');
  if (fimDoDia(k.validoAte) < Date.now()) return negar(403, `Licença vencida em ${k.validoAte.split('-').reverse().join('/')}. Contate o fornecedor para renovar.`);
  if (!instalacao || typeof instalacao !== 'string' || instalacao.length > 100) return res.status(400).json({ erro: 'Instalação inválida' });
  if (k.instalacao && k.instalacao !== instalacao) {
    return negar(409, 'Esta chave já está ativada em outra instalação. Peça ao fornecedor para liberar a chave.');
  }
  if (!k.instalacao) {
    if (!ativando) return negar(409, 'Licença não ativada nesta instalação.');
    k.instalacao = instalacao; k.ativadaEm = new Date().toISOString();
  }
  k.nomeMaquina = String(nome || '').slice(0, 100);
  k.versao = String(versao || '').slice(0, 20);
  k.ultimoContato = new Date().toISOString();
  k.ultimoIp = req.ip;
  salvarChaves();
  const agora = Date.now();
  res.json(assinar({
    chave: k.chave, instalacao, cliente: k.cliente, maxTelas: k.maxTelas,
    validoAte: fimDoDia(k.validoAte),
    renovarAte: Math.min(fimDoDia(k.validoAte), agora + CARENCIA_DIAS * DIA),
    emitidoEm: agora,
  }));
}
app.post('/api/v1/ativar', limite(20, 15 * 60 * 1000), (req, res) => emitir(req, res, true));
app.post('/api/v1/renovar', limite(60, 15 * 60 * 1000), (req, res) => emitir(req, res, false));

// Status das telas, enviado pelo app do cliente a cada minuto
app.post('/api/v1/status', limite(300, 15 * 60 * 1000), (req, res) => {
  const { chave, instalacao } = req.body || {};
  const k = acharChave(chave);
  if (!k || !k.instalacao || k.instalacao !== instalacao) return res.status(403).json({ erro: 'Instalação não reconhecida' });
  monitor.receber(k, req.body);
  res.json({ ok: true });
});

// ===== Painel do fornecedor =====
app.get('/api/sessao', (req, res) => res.json({ configurado: !!config.senhaHash, logado: sessaoValida(req) }));
app.post('/api/configurar', limite(5, 15 * 60 * 1000), (req, res) => {
  if (config.senhaHash) return res.status(400).json({ erro: 'Já configurado' });
  // em servidor público, exige o código de instalação (definido na variável SETUP_CODE)
  if (process.env.SETUP_CODE && req.body.codigo !== process.env.SETUP_CODE) return res.status(403).json({ erro: 'Código de instalação incorreto' });
  if (!req.body.senha || String(req.body.senha).length < 8) return res.status(400).json({ erro: 'A senha precisa ter pelo menos 8 caracteres' });
  config.senhaHash = hashSenha(String(req.body.senha)); gravar(F.config, config);
  criarSessao(res, req); res.json({ ok: true });
});
app.post('/api/login', limite(8, 15 * 60 * 1000), (req, res) => {
  if (!confereSenha(req.body.senha, config.senhaHash)) return res.status(401).json({ erro: 'Senha incorreta' });
  criarSessao(res, req); res.json({ ok: true });
});
app.post('/api/logout', (req, res) => { res.setHeader('Set-Cookie', 'sessao_lic=; Path=/; Max-Age=0'); res.json({ ok: true }); });

app.get('/api/chaves', admin, (req, res) => {
  const agora = Date.now();
  res.json({
    servidor: URL_PUBLICA, carenciaDias: CARENCIA_DIAS,
    chaves: chaves.map(k => ({ ...k,
      vencida: fimDoDia(k.validoAte) < agora,
      online: k.ultimoContato ? agora - Date.parse(k.ultimoContato) < 8 * 3600 * 1000 : false })),
  });
});

function aplicar(k, b) {
  if (b.cliente !== undefined) k.cliente = String(b.cliente).slice(0, 120);
  if (b.contato !== undefined) k.contato = String(b.contato).slice(0, 200);
  if (b.obs !== undefined) k.obs = String(b.obs).slice(0, 500);
  if (b.validoAte !== undefined && /^\d{4}-\d{2}-\d{2}$/.test(b.validoAte)) k.validoAte = b.validoAte;
  if (b.maxTelas !== undefined) { const n = Number(b.maxTelas); if (Number.isFinite(n) && n >= 1) k.maxTelas = Math.min(Math.round(n), 1000); }
  if (b.ativa !== undefined) k.ativa = !!b.ativa;
  if (b.monitorar !== undefined) k.monitorar = !!b.monitorar;
}
app.post('/api/chaves', admin, (req, res) => {
  if (!req.body.cliente) return res.status(400).json({ erro: 'Informe o cliente' });
  const k = { chave: novaChave(), cliente: '', contato: '', obs: '', validoAte: new Date(Date.now() + 30 * DIA).toISOString().slice(0, 10),
              maxTelas: 3, ativa: true, criadaEm: new Date().toISOString(), instalacao: null };
  aplicar(k, req.body); chaves.push(k); salvarChaves(); res.json(k);
});
app.put('/api/chaves/:chave', admin, (req, res) => {
  const k = acharChave(req.params.chave); if (!k) return res.status(404).json({ erro: 'Chave não encontrada' });
  aplicar(k, req.body);
  if (req.body.estenderDias) {
    const base = Math.max(Date.now(), fimDoDia(k.validoAte));
    k.validoAte = new Date(base + Number(req.body.estenderDias) * DIA).toISOString().slice(0, 10);
  }
  if (req.body.liberarInstalacao) { k.instalacao = null; k.nomeMaquina = ''; }
  salvarChaves(); res.json(k);
});
app.delete('/api/chaves/:chave', admin, (req, res) => {
  chaves = chaves.filter(k => normalizar(k.chave) !== normalizar(req.params.chave)); salvarChaves(); res.json({ ok: true });
});

// ===== App Android das TVs: versão publicada pelo fornecedor =====
const { apkInfo, PACOTE_TV } = require('./apk-info');
const APP_DIR = path.join(DATA_DIR, 'app');
fs.mkdirSync(APP_DIR, { recursive: true });
const APP_APK = path.join(APP_DIR, 'painel-tv.apk'), APP_META = path.join(APP_DIR, 'meta.json');
const metaApp = () => ler(APP_META, null);

// cliente com licença válida e instalação reconhecida
function clienteValido(req) {
  const { chave, instalacao } = req.body || {};
  const k = acharChave(chave);
  return k && k.ativa && k.instalacao && k.instalacao === instalacao && fimDoDia(k.validoAte) >= Date.now() ? k : null;
}
app.post('/api/v1/app-tv', limite(60, 15 * 60 * 1000), (req, res) => {
  if (!clienteValido(req)) return res.status(403).json({ erro: 'Licença inválida' });
  const m = metaApp();
  if (!m) return res.status(404).json({ erro: 'Nenhuma versão publicada' });
  res.json(m);
});
app.post('/api/v1/app-tv/apk', limite(20, 15 * 60 * 1000), (req, res) => {
  if (!clienteValido(req)) return res.status(403).json({ erro: 'Licença inválida' });
  if (!metaApp()) return res.status(404).json({ erro: 'Nenhuma versão publicada' });
  res.sendFile(APP_APK, { headers: { 'Content-Type': 'application/vnd.android.package-archive' } });
});

app.get('/api/app-tv', admin, (req, res) => {
  const versoes = {};
  for (const c of monitor.painel()) for (const t of c.telas) {
    const v = t.app || 'navegador'; versoes[v] = (versoes[v] || 0) + 1;
  }
  res.json({ publicada: metaApp(), versoes });
});
app.post('/api/app-tv', admin, express.raw({ type: () => true, limit: '200mb' }), (req, res) => {
  let i;
  try { i = apkInfo(req.body); } catch (e) { return res.status(400).json({ erro: 'Arquivo inválido: ' + e.message }); }
  if (i.pacote !== PACOTE_TV) return res.status(400).json({ erro: `Este APK não é o Painel TV (pacote ${i.pacote}).` });
  const atual = metaApp();
  if (atual && i.versionCode <= atual.versionCode) {
    return res.status(400).json({ erro: `A versão enviada (${i.versionName}, código ${i.versionCode}) não é mais nova que a publicada (${atual.versionName}, código ${atual.versionCode}). Aumente o versionCode no build.gradle.` });
  }
  fs.writeFileSync(APP_APK + '.tmp', req.body); fs.renameSync(APP_APK + '.tmp', APP_APK);
  const meta = { versionCode: i.versionCode, versionName: i.versionName, sha256: i.sha256, tamanho: i.tamanho, publicadoEm: new Date().toISOString() };
  gravar(APP_META, meta);
  res.json(meta);
});

// ===== Central de monitoramento e avisos =====
app.get('/api/monitor', admin, (req, res) => res.json(monitor.painel()));
app.get('/api/avisos', admin, (req, res) => res.json(monitor.publicoAvisos()));
app.put('/api/avisos', admin, (req, res) => {
  try { monitor.atualizarAvisos(req.body || {}); res.json(monitor.publicoAvisos()); }
  catch (e) { res.status(400).json({ erro: e.message }); }
});
app.post('/api/avisos/teste', admin, async (req, res) => {
  const r = await monitor.enviar('✅ Teste do Painel de Anúncios: os avisos estão funcionando.', { teste: true });
  if (!Object.keys(r).length) return res.status(400).json({ erro: 'Nenhum canal ativo e configurado.' });
  res.json(r);
});
app.post('/api/avisos/telegram-chat', admin, async (req, res) => {
  try { res.json(await monitor.descobrirChatTelegram()); } catch (e) { res.status(400).json({ erro: e.message }); }
});

// arquivo que acompanha o app do cliente (endereço deste servidor + chave pública)
app.get('/api/licenca-config.json', admin, (req, res) => {
  res.set('Content-Disposition', 'attachment; filename="licenca-config.json"');
  res.json({ servidor: URL_PUBLICA, chavePublica: chavePublicaPem });
});

app.listen(PORT, () => {
  console.log(`Servidor de licenças em ${URL_PUBLICA} (porta ${PORT})`);
  if (!config.senhaHash) console.log('Abra o endereço acima no navegador para criar a senha do painel.');
});
