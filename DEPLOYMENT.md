# Publicação do FlowForge

## Demonstração para o portfólio

A demo publicada está em [flowforge-demo-8ph.pages.dev](https://flowforge-demo-8ph.pages.dev/).

O build de portfólio abre a demo na raiz e a galeria em `/templates`. A demo usa os templates do projeto e executa o exemplo escolhido no navegador, sem serviços de backend. Quando a aplicação completa ganhar um endereço, defina `VITE_FLOWFORGE_APP_URL` no ambiente do build para exibir o link externo na demo.

```sh
npm --prefix frontend ci
npm --prefix frontend run build:portfolio
npx wrangler pages deploy frontend/dist-portfolio --project-name flowforge-demo
```

Use um projeto Pages dedicado à demo. Para deploy pelo Git, selecione `frontend` como diretório raiz, `npm run build:portfolio` como comando de build e `dist-portfolio` como diretório de saída. O endereço publicado fica em `*.pages.dev`.

## Aplicação completa na Oracle Cloud

Para manter o aplicativo completo independente do PC, use uma VM Ampere A1 elegível para Always Free na região da conta e instale Docker Engine com Compose. A elegibilidade e capacidade devem ser verificadas no painel antes de provisionar. A Oracle pode recolher instâncias ociosas. Mantenha os backups fora da VM. Use o Cloudflare Tunnel descrito abaixo para conectar a VM ao domínio público.

## Requisitos da aplicação completa

Use um servidor com Docker Engine e Docker Compose 2.24.4 ou posterior. Com Cloudflare Tunnel, o servidor precisa de conectividade de saída para o Cloudflare na porta 7844. O Cloudflare termina o HTTPS público e o `cloudflared` encaminha ao Caddy pela rede privada do Docker. [Configuração do Cloudflare Tunnel](https://developers.cloudflare.com/tunnel/get-started/) · [Mesclagem de arquivos Compose](https://docs.docker.com/reference/compose-file/merge/)

## Configuração e inicialização

```sh
cp .env.production.example .env.production
chmod 600 .env.production
```

Preencha o arquivo com o domínio, as credenciais do SMTP com STARTTLS e segredos exclusivos do servidor. Use senhas distintas para banco e fila. Gere as chaves JWT e do cofre separadamente com `openssl rand -base64 32` e preencha `FLOWFORGE_CREDENTIAL_KEYS` no formato `v1=<chave>`. Se o provedor fornecer senha SMTP com caracteres especiais, verifique o formato do `.env` e use aspas simples para valores literais.

## Publicação pelo Cloudflare Tunnel

1. Crie um túnel gerenciado no painel do Cloudflare. Na rota de aplicação publicada, selecione o domínio que consta em `FLOWFORGE_DOMAIN`, por exemplo `app.exemplo.com`, e defina o serviço como `http://gateway:80`. Se configurar **HTTP Host Header** na origem, use esse mesmo domínio. [Criação de túnel e rota](https://developers.cloudflare.com/tunnel/get-started/)
2. Configure o redirecionamento HTTP para HTTPS no Cloudflare e mantenha as rotas `/api/*` fora de regras de cache que forcem armazenamento.
3. Guarde o token desse túnel em `.cloudflare-tunnel-token`, na raiz do projeto no servidor. Em um servidor Linux com Docker rootful, permita leitura ao UID `65532` que executa o conector com `sudo chown 65532:65532 .cloudflare-tunnel-token` e `sudo chmod 0400 .cloudflare-tunnel-token`. [Token de túnel por arquivo](https://developers.cloudflare.com/tunnel/reference/run-parameters/#token-file)

```sh
docker compose --env-file .env.production -f docker-compose.yml -f docker-compose.production.yml -f docker-compose.cloudflare.yml config --quiet
docker compose --env-file .env.production -f docker-compose.yml -f docker-compose.production.yml -f docker-compose.cloudflare.yml up --build -d
docker compose --env-file .env.production -f docker-compose.yml -f docker-compose.production.yml -f docker-compose.cloudflare.yml ps
```

O modo Tunnel mantém todas as portas dos containers privadas. A API usa `CF-Connecting-IP` para identificar a origem das requisições nos limites de login e recuperação. Mantenha esse cabeçalho na configuração da zona. [Cabeçalhos HTTP do Cloudflare](https://developers.cloudflare.com/fundamentals/reference/http-headers/#cf-connecting-ip)

## Publicação direta com Caddy

Para publicar diretamente com Caddy, use apenas `docker-compose.yml` e `docker-compose.production.yml`, aponte o DNS para o servidor e permita tráfego TCP de entrada nas portas 80 e 443. Nesse modo, o Caddy recebe as conexões diretamente e emite o certificado. [HTTPS automático do Caddy](https://caddyserver.com/docs/automatic-https)

## Verificação antes de abrir o acesso

Confira o redirecionamento HTTP para HTTPS e abra o site pelo domínio. Com uma conta de teste, verifique cadastro, login, renovação de sessão, recuperação por e-mail, isolamento entre workspaces e uma execução pelo editor até aparecer **Concluído**. Confirme a resposta de prontidão da API dentro da rede do Compose e monitore os logs de `gateway`, `api` e `worker` durante o teste.

## Backup

Execute o dump em um shell no servidor e armazene a cópia fora dele. Guarde também, de forma separada e protegida, as chaves do cofre necessárias para ler credenciais restauradas. Teste a restauração em um banco descartável antes de depender do backup.

```sh
umask 077
docker compose --env-file .env.production -f docker-compose.yml -f docker-compose.production.yml \
  exec -T postgres pg_dump -U flowforge -d flowforge -Fc > "flowforge-$(date +%F-%H%M%S).dump"
```
