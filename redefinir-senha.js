// Esqueceu a senha do painel? Rode:  npm run redefinir-senha
// Apaga a senha atual; no próximo acesso o painel pede a chave de licença e uma nova senha.
const fs = require('fs');
const path = require('path');
const arq = path.join(process.env.DATA_DIR || path.join(__dirname, 'data'), 'config.json');
const c = JSON.parse(fs.readFileSync(arq, 'utf8'));
delete c.senhaHash;
c.versaoSessao = (c.versaoSessao || 0) + 1;
fs.writeFileSync(arq, JSON.stringify(c, null, 2));
console.log('Senha apagada. Reinicie o painel e abra-o no navegador para criar uma nova (será pedida a chave de licença).');
