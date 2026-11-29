// Senha do painel, sessões (cookie assinado) e limite de tentativas.
const crypto = require('crypto');

function hashSenha(senha, sal = crypto.randomBytes(16).toString('hex')) {
  return sal + ':' + crypto.scryptSync(String(senha), sal, 64).toString('hex');
}
function confereSenha(senha, h) {
  if (!h || senha == null) return false;
  const [sal, hash] = h.split(':');
  const a = Buffer.from(hash, 'hex'), b = crypto.scryptSync(String(senha), sal, 64);
  return a.length === b.length && crypto.timingSafeEqual(a, b);
}
function igual(a, b) {
  const x = Buffer.from(String(a || '')), y = Buffer.from(String(b || ''));
  return x.length === y.length && crypto.timingSafeEqual(x, y);
}

function lerCookie(req, nome) {
  const m = (req.headers.cookie || '').match(new RegExp('(?:^|;\\s*)' + nome + '=([^;]*)'));
  return m ? decodeURIComponent(m[1]) : null;
}
function setCookie(req, res, nome, valor, maxAgeSeg) {
  const c = `${nome}=${encodeURIComponent(valor)}; HttpOnly; SameSite=Lax; Path=/; Max-Age=${maxAgeSeg}${req.secure ? '; Secure' : ''}`;
  const atual = res.getHeader('Set-Cookie');
  res.setHeader('Set-Cookie', atual ? [].concat(atual, c) : c);
}

// Sessões assinadas com HMAC: sobrevivem a reinícios; trocar a senha derruba todas.
function sessoes(config) {
  const DURACAO = 7 * 24 * 3600;
  const hmac = s => crypto.createHmac('sha256', config.segredo).update(s).digest('base64url');
  return {
    criar(req, res) {
      const v = Buffer.from(JSON.stringify({ exp: Date.now() + DURACAO * 1000, v: config.versaoSessao || 0 })).toString('base64url');
      setCookie(req, res, 'sessao', `${v}.${hmac(v)}`, DURACAO);
    },
    encerrar(req, res) { setCookie(req, res, 'sessao', '', 0); },
    valida(req) {
      const c = lerCookie(req, 'sessao'); if (!c) return false;
      const [v, h] = c.split('.');
      if (!v || !h || !igual(hmac(v), h)) return false;
      try { const p = JSON.parse(Buffer.from(v, 'base64url')); return p.exp > Date.now() && p.v === (config.versaoSessao || 0); }
      catch { return false; }
    },
  };
}

// Limite de tentativas por IP (em memória)
function limite(max, janelaMs, msg = 'Muitas tentativas. Aguarde alguns minutos e tente de novo.') {
  const mapa = new Map();
  setInterval(() => { const a = Date.now(); for (const [k, t] of mapa) if (!t.some(x => a - x < janelaMs)) mapa.delete(k); }, janelaMs).unref();
  return (req, res, next) => {
    const agora = Date.now();
    const t = (mapa.get(req.ip) || []).filter(x => agora - x < janelaMs);
    if (t.length >= max) return res.status(429).json({ erro: msg });
    t.push(agora); mapa.set(req.ip, t); next();
  };
}

const sha256 = s => crypto.createHash('sha256').update(String(s)).digest('hex');

module.exports = { hashSenha, confereSenha, igual, lerCookie, setCookie, sessoes, limite, sha256 };
