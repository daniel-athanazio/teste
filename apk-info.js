// Lê pacote, versionCode e versionName de um APK (sem dependências e sem ferramentas do Android).
// Um APK é um ZIP; o AndroidManifest.xml dentro dele está em XML binário (AXML).
const zlib = require('zlib');
const crypto = require('crypto');
const fs = require('fs');

function lerDoZip(buf, nome) {
  // fim do diretório central (EOCD)
  let eocd = -1;
  for (let i = buf.length - 22; i >= Math.max(0, buf.length - 65557); i--) {
    if (buf.readUInt32LE(i) === 0x06054b50) { eocd = i; break; }
  }
  if (eocd < 0) throw new Error('Arquivo não é um APK/ZIP válido');
  const total = buf.readUInt16LE(eocd + 10);
  let p = buf.readUInt32LE(eocd + 16);
  for (let n = 0; n < total; n++) {
    if (buf.readUInt32LE(p) !== 0x02014b50) break;
    const metodo = buf.readUInt16LE(p + 10), tamComp = buf.readUInt32LE(p + 20);
    const lenNome = buf.readUInt16LE(p + 28), lenExtra = buf.readUInt16LE(p + 30), lenCom = buf.readUInt16LE(p + 32);
    const local = buf.readUInt32LE(p + 42);
    const nomeEntrada = buf.toString('utf8', p + 46, p + 46 + lenNome);
    if (nomeEntrada === nome) {
      const ini = local + 30 + buf.readUInt16LE(local + 26) + buf.readUInt16LE(local + 28);
      const dados = buf.subarray(ini, ini + tamComp);
      return metodo === 0 ? dados : zlib.inflateRawSync(dados);
    }
    p += 46 + lenNome + lenExtra + lenCom;
  }
  throw new Error(`${nome} não encontrado no APK`);
}

// Lê os atributos do elemento <manifest> do XML binário
function lerManifesto(x) {
  const ATTR_VERSION_CODE = 0x0101021b, ATTR_VERSION_NAME = 0x0101021c;
  let strings = [], recursos = [], p = x.readUInt16LE(2); // pula o cabeçalho do arquivo
  while (p < x.length) {
    const tipo = x.readUInt16LE(p), tamCab = x.readUInt16LE(p + 2), tam = x.readUInt32LE(p + 4);
    if (tipo === 0x0001) { // tabela de textos
      const qtd = x.readUInt32LE(p + 8), flags = x.readUInt32LE(p + 16), ini = x.readUInt32LE(p + 20);
      const utf8 = (flags & 0x100) !== 0;
      for (let i = 0; i < qtd; i++) {
        let o = p + ini + x.readUInt32LE(p + 28 + i * 4);
        if (utf8) {
          o += (x[o] & 0x80) ? 2 : 1;                 // tamanho em caracteres
          let len = x[o]; if (len & 0x80) { len = ((len & 0x7f) << 8) | x[o + 1]; o += 2; } else o += 1;
          strings.push(x.toString('utf8', o, o + len));
        } else {
          let len = x.readUInt16LE(o); if (len & 0x8000) { len = ((len & 0x7fff) << 16) | x.readUInt16LE(o + 2); o += 4; } else o += 2;
          strings.push(x.toString('utf16le', o, o + len * 2));
        }
      }
    } else if (tipo === 0x0180) { // mapa de IDs de recurso
      for (let o = p + 8; o < p + tam; o += 4) recursos.push(x.readUInt32LE(o));
    } else if (tipo === 0x0102) { // início de elemento
      const nome = strings[x.readUInt32LE(p + 20)];
      if (nome === 'manifest') {
        const iniAttr = x.readUInt16LE(p + 24), tamAttr = x.readUInt16LE(p + 26), qtd = x.readUInt16LE(p + 28);
        const r = {};
        for (let i = 0; i < qtd; i++) {
          const a = p + 16 + iniAttr + i * tamAttr;
          const idx = x.readUInt32LE(a + 4), raw = x.readInt32LE(a + 8), tipoDado = x[a + 15], dado = x.readUInt32LE(a + 16);
          const nomeAttr = strings[idx], idRec = recursos[idx];
          const valor = raw >= 0 ? strings[raw] : (tipoDado === 0x03 ? strings[dado] : dado);
          if (nomeAttr === 'package') r.pacote = valor;
          else if (nomeAttr === 'versionCode' || idRec === ATTR_VERSION_CODE) r.versionCode = Number(valor);
          else if (nomeAttr === 'versionName' || idRec === ATTR_VERSION_NAME) r.versionName = String(valor);
        }
        return r;
      }
    }
    p += tam || tamCab;
  }
  throw new Error('Manifesto do APK não encontrado');
}

/** Informações de um APK (Buffer ou caminho de arquivo). */
function apkInfo(entrada) {
  const buf = Buffer.isBuffer(entrada) ? entrada : fs.readFileSync(entrada);
  const m = lerManifesto(lerDoZip(buf, 'AndroidManifest.xml'));
  if (!m.pacote || !Number.isInteger(m.versionCode)) throw new Error('Não foi possível ler a versão do APK');
  return { ...m, tamanho: buf.length, sha256: crypto.createHash('sha256').update(buf).digest('hex') };
}

module.exports = { apkInfo, PACOTE_TV: 'br.com.painelanuncios.tv' };
