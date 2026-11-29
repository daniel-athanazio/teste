// Central de monitoramento: recebe o status das telas de cada cliente e avisa o fornecedor
// quando uma tela fica offline (ou o sistema inteiro do cliente para de responder).
// Canais de aviso: Telegram, WhatsApp (CallMeBot), e-mail (SMTP) e webhook.
const fs = require('fs');
const path = require('path');
const nodemailer = require('nodemailer');

const TELEGRAM_API = process.env.TELEGRAM_API || 'https://api.telegram.org';
const CALLMEBOT_API = process.env.CALLMEBOT_API || 'https://api.callmebot.com';
const APP_OFFLINE_SEG = Number(process.env.APP_OFFLINE_SEG) || 180;   // sem notícias do sistema do cliente
const AVALIAR_SEG = Number(process.env.AVALIAR_SEG) || 30;
const FUSO = process.env.FUSO || 'America/Sao_Paulo';

module.exports = function createMonitor({ DATA_DIR, config, salvarConfig, chaves, acharChave }) {
  const ARQ = path.join(DATA_DIR, 'status.json');
  let status = {};   // chave -> { recebidoEm, telas, janela, fusoMin, versao }
  try { status = JSON.parse(fs.readFileSync(ARQ, 'utf8')); } catch {}
  const salvar = () => { fs.writeFileSync(ARQ + '.tmp', JSON.stringify(status)); fs.renameSync(ARQ + '.tmp', ARQ); };
  setInterval(salvar, 60 * 1000).unref();

  config.avisos = Object.assign({
    atrasoMin: 3,
    telegram: { ativo: false, token: '', chatId: '' },
    whatsapp: { ativo: false, telefone: '', apikey: '' },
    email: { ativo: false, host: '', porta: 587, seguro: false, usuario: '', senha: '', de: '', para: '' },
    webhook: { ativo: false, url: '' },
  }, config.avisos);

  const alertas = new Map(); // id -> { chave, cliente, nome, tipo, desde, detectadoEm, avisado }
  const historico = [];      // últimos avisos enviados
  const hora = t => new Date(t).toLocaleString('pt-BR', { timeZone: FUSO, day: '2-digit', month: '2-digit', hour: '2-digit', minute: '2-digit' });
  const duracao = ms => { const m = Math.round(ms / 60000); return m < 1 ? 'menos de 1 min' : m < 60 ? `${m} min` : `${Math.floor(m / 60)} h ${m % 60} min`; };

  // ---------- recebimento do status (chamado pelo app do cliente) ----------
  function receber(k, b) {
    const telas = Array.isArray(b.telas) ? b.telas.slice(0, 500).map(t => ({
      id: String(t.id || '').slice(0, 60), nome: String(t.nome || '').slice(0, 60),
      online: !!t.online, monitorar: t.monitorar !== false,
      ultimoContato: Number(t.ultimoContato) || null,
      exibindo: t.exibindo ? String(t.exibindo).slice(0, 120) : null,
      ip: t.ip ? String(t.ip).slice(0, 60) : null,
      app: t.app ? String(t.app).slice(0, 20) : null,
    })) : [];
    const hhmm = s => (/^([01]\d|2[0-3]):[0-5]\d$/.test(s) ? s : null);
    status[k.chave] = {
      recebidoEm: Date.now(), telas,
      janela: { inicio: hhmm(b.janela && b.janela.inicio) || '00:00', fim: hhmm(b.janela && b.janela.fim) || '23:59' },
      fusoMin: Number.isFinite(Number(b.fusoMin)) ? Number(b.fusoMin) : 180,
      versao: String(b.versao || '').slice(0, 20),
    };
  }

  // horário de alerta do cliente, no fuso do cliente
  function dentroJanela(st) {
    const local = new Date(Date.now() - st.fusoMin * 60000);
    const m = local.getUTCHours() * 60 + local.getUTCMinutes();
    const p = s => { const [h, mm] = s.split(':').map(Number); return h * 60 + mm; };
    const a = p(st.janela.inicio), b = p(st.janela.fim);
    return a <= b ? m >= a && m <= b : m >= a || m <= b;
  }

  // ---------- avaliação periódica ----------
  async function avaliar() {
    const agora = Date.now();
    const atraso = (config.avisos.atrasoMin || 0) * 60000;
    const ativos = new Map();
    for (const k of chaves()) {
      const st = status[k.chave];
      if (!st || !k.ativa || k.monitorar === false || !k.instalacao) continue;
      if (agora - st.recebidoEm > APP_OFFLINE_SEG * 1000) {
        ativos.set(`${k.chave}|app`, { chave: k.chave, cliente: k.cliente, tipo: 'app', nome: 'Sistema inteiro', desde: st.recebidoEm, janela: dentroJanela(st) });
      } else {
        for (const t of st.telas) {
          if (t.monitorar && !t.online && t.ultimoContato) {
            ativos.set(`${k.chave}|${t.id}`, { chave: k.chave, cliente: k.cliente, tipo: 'tela', nome: t.nome, desde: t.ultimoContato, janela: dentroJanela(st) });
          }
        }
      }
    }
    const caiu = [], voltou = [];
    for (const [id, a] of ativos) {
      let e = alertas.get(id);
      if (!e) { e = { ...a, detectadoEm: agora, avisado: false }; alertas.set(id, e); }
      e.cliente = a.cliente; e.nome = a.nome;
      if (!e.avisado && a.janela && agora - e.detectadoEm >= atraso) { e.avisado = true; caiu.push(e); }
    }
    for (const [id, e] of alertas) {
      if (ativos.has(id)) continue;
      alertas.delete(id);
      const [chave, telaId] = id.split('|');
      const st = status[chave];
      const k = chaves().find(x => x.chave === chave);
      // tela removida, cliente silenciado ou bloqueado: encerra sem avisar
      const sumiu = !k || !k.ativa || k.monitorar === false || (telaId !== 'app' && st && !st.telas.some(t => t.id === telaId));
      if (e.avisado && !sumiu) voltou.push({ ...e, durou: agora - e.desde });
    }
    if (!caiu.length && !voltou.length) return;
    const linhas = [];
    if (caiu.length) {
      linhas.push('🔴 Painel de Anúncios — com problema');
      for (const e of caiu) linhas.push(e.tipo === 'app'
        ? `• ${e.cliente}: SISTEMA SEM COMUNICAÇÃO desde ${hora(e.desde)} (computador/servidor desligado ou sem internet)`
        : `• ${e.cliente}: ${e.nome} offline desde ${hora(e.desde)}`);
    }
    if (voltou.length) {
      if (linhas.length) linhas.push('');
      linhas.push('🟢 Voltou ao normal');
      for (const e of voltou) linhas.push(`• ${e.cliente}: ${e.tipo === 'app' ? 'sistema' : e.nome} (ficou ${duracao(e.durou)} fora)`);
    }
    await enviar(linhas.join('\n'), { caiu, voltou });
  }
  setInterval(() => avaliar().catch(e => console.error('[monitor]', e.message)), AVALIAR_SEG * 1000).unref();

  // ---------- envio ----------
  async function enviar(texto, dados) {
    const c = config.avisos, resultados = {};
    const tarefas = [];
    if (c.telegram.ativo && c.telegram.token && c.telegram.chatId) tarefas.push(['telegram', async () => {
      const r = await fetch(`${TELEGRAM_API}/bot${c.telegram.token}/sendMessage`, {
        method: 'POST', headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ chat_id: c.telegram.chatId, text: texto }), signal: AbortSignal.timeout(15000) });
      const j = await r.json().catch(() => ({}));
      if (!r.ok || j.ok === false) throw new Error(j.description || `HTTP ${r.status}`);
    }]);
    if (c.whatsapp.ativo && c.whatsapp.telefone && c.whatsapp.apikey) tarefas.push(['whatsapp', async () => {
      const u = `${CALLMEBOT_API}/whatsapp.php?phone=${encodeURIComponent(c.whatsapp.telefone)}&text=${encodeURIComponent(texto)}&apikey=${encodeURIComponent(c.whatsapp.apikey)}`;
      const r = await fetch(u, { signal: AbortSignal.timeout(20000) });
      const t = await r.text();
      if (!r.ok || !/queued|sent|success/i.test(t)) throw new Error(t.replace(/<[^>]*>/g, ' ').replace(/\s+/g, ' ').trim().slice(0, 150) || `HTTP ${r.status}`);
    }]);
    if (c.email.ativo && c.email.host && c.email.para) tarefas.push(['email', async () => {
      const tr = nodemailer.createTransport({
        host: c.email.host, port: Number(c.email.porta) || 587, secure: !!c.email.seguro,
        auth: c.email.usuario ? { user: c.email.usuario, pass: c.email.senha } : undefined,
        connectionTimeout: 15000, disableFileAccess: true, disableUrlAccess: true,
      });
      await tr.sendMail({ from: c.email.de || c.email.usuario, to: c.email.para, subject: texto.split('\n')[0], text: texto });
    }]);
    if (c.webhook.ativo && c.webhook.url) tarefas.push(['webhook', async () => {
      const r = await fetch(c.webhook.url, { method: 'POST', headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ texto, ...dados, enviadoEm: new Date().toISOString() }), signal: AbortSignal.timeout(15000) });
      if (!r.ok) throw new Error(`HTTP ${r.status}`);
    }]);
    await Promise.all(tarefas.map(async ([nome, f]) => {
      try { await f(); resultados[nome] = 'ok'; } catch (e) { resultados[nome] = 'erro: ' + e.message; console.error(`[aviso ${nome}]`, e.message); }
    }));
    historico.unshift({ em: Date.now(), texto, resultados });
    historico.splice(30);
    return resultados;
  }

  // ---------- painel ----------
  function painel() {
    const agora = Date.now();
    return chaves().filter(k => k.instalacao).map(k => {
      const st = status[k.chave];
      const appOnline = !!st && agora - st.recebidoEm <= APP_OFFLINE_SEG * 1000;
      return {
        chave: k.chave, cliente: k.cliente, contato: k.contato, ativa: k.ativa, monitorar: k.monitorar !== false,
        appOnline, recebidoEm: st ? st.recebidoEm : null, janela: st ? st.janela : null,
        dentroJanela: st ? dentroJanela(st) : true,
        telas: st ? st.telas.map(t => ({ ...t, alertando: (alertas.get(`${k.chave}|${t.id}`) || {}).avisado || false })) : [],
        alertandoApp: (alertas.get(`${k.chave}|app`) || {}).avisado || false,
      };
    });
  }

  function publicoAvisos() {
    const c = config.avisos;
    return {
      atrasoMin: c.atrasoMin,
      telegram: { ativo: c.telegram.ativo, chatId: c.telegram.chatId, temToken: !!c.telegram.token },
      whatsapp: { ativo: c.whatsapp.ativo, telefone: c.whatsapp.telefone, temApikey: !!c.whatsapp.apikey },
      email: { ...c.email, senha: undefined, temSenha: !!c.email.senha },
      webhook: { ...c.webhook },
      historico,
    };
  }

  function atualizarAvisos(b) {
    const c = config.avisos;
    const str = (v, n = 300) => String(v == null ? '' : v).trim().slice(0, n);
    if (b.atrasoMin !== undefined) { const n = Number(b.atrasoMin); if (Number.isFinite(n)) c.atrasoMin = Math.max(0, Math.min(120, Math.round(n))); }
    if (b.telegram) {
      if (b.telegram.ativo !== undefined) c.telegram.ativo = !!b.telegram.ativo;
      if (b.telegram.token) c.telegram.token = str(b.telegram.token);
      if (b.telegram.chatId !== undefined) c.telegram.chatId = str(b.telegram.chatId, 40);
    }
    if (b.whatsapp) {
      if (b.whatsapp.ativo !== undefined) c.whatsapp.ativo = !!b.whatsapp.ativo;
      if (b.whatsapp.telefone !== undefined) c.whatsapp.telefone = str(b.whatsapp.telefone, 20).replace(/[^\d+]/g, '');
      if (b.whatsapp.apikey) c.whatsapp.apikey = str(b.whatsapp.apikey, 60);
    }
    if (b.email) {
      for (const f of ['host', 'usuario', 'de', 'para']) if (b.email[f] !== undefined) c.email[f] = str(b.email[f]);
      if (b.email.porta !== undefined) c.email.porta = Number(b.email.porta) || 587;
      if (b.email.seguro !== undefined) c.email.seguro = !!b.email.seguro;
      if (b.email.senha) c.email.senha = str(b.email.senha);
      if (b.email.ativo !== undefined) c.email.ativo = !!b.email.ativo;
    }
    if (b.webhook) {
      if (b.webhook.ativo !== undefined) c.webhook.ativo = !!b.webhook.ativo;
      if (b.webhook.url !== undefined) {
        const u = str(b.webhook.url, 500);
        if (u && !/^https?:\/\//.test(u)) throw new Error('O webhook precisa começar com http:// ou https://');
        c.webhook.url = u;
      }
    }
    salvarConfig();
  }

  // Descobre o chat ID: a pessoa manda qualquer mensagem para o bot e clica no botão
  async function descobrirChatTelegram() {
    const t = config.avisos.telegram.token;
    if (!t) throw new Error('Salve primeiro o token do bot.');
    const r = await fetch(`${TELEGRAM_API}/bot${t}/getUpdates`, { signal: AbortSignal.timeout(15000) });
    const j = await r.json().catch(() => ({}));
    if (!j.ok) throw new Error(j.description || 'Token do bot inválido');
    const ult = (j.result || []).reverse().find(u => (u.message || u.channel_post));
    if (!ult) throw new Error('Nenhuma mensagem encontrada. Envie "oi" para o seu bot no Telegram e tente de novo.');
    const chat = (ult.message || ult.channel_post).chat;
    config.avisos.telegram.chatId = String(chat.id); salvarConfig();
    return { chatId: String(chat.id), nome: chat.title || [chat.first_name, chat.last_name].filter(Boolean).join(' ') };
  }

  return { receber, avaliar, enviar, painel, publicoAvisos, atualizarAvisos, descobrirChatTelegram };
};
