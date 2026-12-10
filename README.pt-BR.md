# FlowForge

O FlowForge é uma plataforma low-code de automação de workflows. Inclui editor visual, publicação de versões, execução distribuída, webhooks, agendamentos e workspaces isolados. Consulte a [arquitetura](ARCHITECTURE.md), o [plano de implementação](PROJECT_PLAN.md) e as [limitações conhecidas](KNOWN_ISSUES.md).

## Execução local

Para hospedar a aplicação em um domínio com HTTPS, consulte o [guia de publicação](DEPLOYMENT.md).

1. Copie `.env.example` para `.env`. Defina senhas distintas em `FLOWFORGE_DB_PASSWORD` e `FLOWFORGE_RABBIT_PASSWORD`. Gere duas chaves diferentes de 32 bytes em Base64 com `openssl rand -base64 32` ou `node -p "require('node:crypto').randomBytes(32).toString('base64')"`. Use uma em `FLOWFORGE_JWT_KEY` e a outra em `FLOWFORGE_CREDENTIAL_KEYS` no formato `v1=<chave>`.
2. Execute `docker compose up --build`. Consulte a prontidão da API com `curl http://localhost:8080/actuator/health/readiness`.
3. Abra o [FlowForge](http://localhost:4173), cadastre-se em **Criar uma conta** e crie um workspace. O servidor web encaminha as requisições `/api` na mesma origem.

Se a interface mostrar **Servidor indisponível**, confira se a API está pronta em `http://localhost:8080/actuator/health/readiness`. A prévia do Vite serve a interface e a galeria, e o login depende da API. Depois que a API subir, use **Tentar novamente** para verificar a sessão.

Para clientes da API, envie `POST /api/v1/auth/register` com um JSON contendo `email`, `displayName` e `password`. A senha deve ter no mínimo 12 caracteres e no máximo 72 bytes em UTF-8. Use o `accessToken` recebido no cabeçalho `Authorization: Bearer <token>` e crie um workspace com `POST /api/v1/workspaces` e o corpo `{"name":"Operações","description":"Automações internas"}`.

O login usa `POST /api/v1/auth/login` com e-mail e senha. Renovação e logout usam POST em `/api/v1/auth/refresh` e `/api/v1/auth/logout` com o cookie de renovação e o cabeçalho `X-FlowForge-Session: 1`. Use HTTPS ou um cliente que aceite cookies Secure em localhost. Liste workspaces por `GET /api/v1/workspaces?page=0&size=25`. Acrescente o identificador à rota para consultar (GET), editar (PUT) ou excluir (DELETE).

## Conta e sessões

Com o JWT, use `GET /api/v1/users/me` para consultar o perfil e `PUT /api/v1/users/me` com `{"displayName":"Novo nome"}` para atualizar o nome. Consulte sessões com `GET /api/v1/auth/sessions` e revogue uma com `DELETE /api/v1/auth/sessions/{id}`. Envie `currentPassword` e `newPassword` em JSON para `POST /api/v1/auth/password`. A troca encerra todas as sessões e exige um novo login.

## Membros e convites

Use o JWT nas rotas abaixo, todas relativas a `/api/v1/workspaces/{workspaceId}`.

| Método e caminho | Operação |
| --- | --- |
| `GET /members` | Lista membros com paginação por `page` e `size`. |
| `PUT /members/{memberId}` | Altera o papel com um corpo como `{"role":"EDITOR"}`. |
| `DELETE /members/{memberId}` | Remove um membro. |
| `POST /invitations` | Cria um convite com `email` e `role`. Retorna o identificador do convite e o código de aceite. |
| `GET /invitations` | Lista convites pendentes com paginação, sem retornar o código de aceite. |
| `DELETE /invitations/{invitationId}` | Revoga um convite pendente. |
| `POST /invitations/accept` | Aceita o convite com `{"token":"<código>"}` usando uma conta com o e-mail convidado. |

`OWNER` gerencia administradores, editores e leitores. `ADMIN` gerencia editores e leitores. Encaminhe o identificador do workspace e o código ao destinatário por um canal privado. O código é retornado apenas na criação e expira em sete dias.

## Recuperação de senha

Envie `{"email":"usuario@example.org"}` para `POST /api/v1/auth/password-reset/request`. A resposta aceita tem o mesmo formato para contas existentes e inexistentes. No Compose, consulte a caixa do Mailpit em `http://localhost:8025`. Envie o código recebido e a nova senha como `{"token":"<código>","newPassword":"<nova senha>"}` para `POST /api/v1/auth/password-reset/confirm`. O código expira em 30 minutos e a redefinição encerra todas as sessões.

Fora do Compose, configure `FLOWFORGE_SMTP_HOST`, `FLOWFORGE_SMTP_PORT` e `FLOWFORGE_MAIL_FROM` para o ambiente. Para SMTP autenticado com STARTTLS, use também `SPRING_MAIL_USERNAME`, `SPRING_MAIL_PASSWORD`, `SPRING_MAIL_PROPERTIES_MAIL_SMTP_AUTH=true`, `SPRING_MAIL_PROPERTIES_MAIL_SMTP_STARTTLS_ENABLE=true` e `SPRING_MAIL_PROPERTIES_MAIL_SMTP_STARTTLS_REQUIRED=true`.

A API limita o cadastro a 60 requisições por endereço IP a cada 15 minutos. Na mesma janela, o login admite 10 tentativas por conta e 60 por endereço. A recuperação admite 3 pedidos por conta e 30 por endereço. A confirmação admite 20 tentativas por endereço. O excesso retorna HTTP 429.

## Workflows e execuções

Na lista do workspace, use **Editar tags** para atribuir até dez tags de 32 caracteres. O filtro usa a tag inteira e ignora maiúsculas e minúsculas. A lista pode ser ordenada por atualização recente ou por nome.

Abra **Explorar templates** no workspace para criar um rascunho a partir de um dos seis exemplos. A galeria pública em `/templates` permite baixar os mesmos arquivos JSON sem autenticação. Os exemplos usam dados de amostra e produzem saídas no relatório de execução. Após publicar, configure os webhooks ou agendamentos indicados no cartão do template.

Use **Exportar JSON** para baixar o rascunho com nome, descrição, tags e definição. Use **Importar JSON** no workspace de destino para criar um rascunho inativo na revisão 1. O arquivo inclui a configuração dos nós do rascunho.

- `GET /api/v1/workspaces/{workspaceId}/workflows?tag=financeiro&sort=NAME` filtra e ordena a lista.
- `PUT /api/v1/workflows/{id}/tags` recebe `{"tags":["financeiro"]}`.
- `GET /api/v1/workflows/{id}/export` gera um objeto com `formatVersion: 1`, `name`, `description`, `tags` e `definition`.
- `POST /api/v1/workspaces/{workspaceId}/workflows/import` recebe esse objeto.

Busque por nome ou descrição com `q` e filtre por `state` em `GET /api/v1/workspaces/{workspaceId}/workflows`. A primeira publicação ativa o workflow. Use `PUT /api/v1/workflows/{workflowId}/state` com `state` igual a `ACTIVE`, `INACTIVE` ou `ARCHIVED` para gerenciar a disponibilidade para execução. Ao desarquivar, o workflow volta ao estado inativo. Use `POST /api/v1/workflows/{workflowId}/duplicate` com `name` para criar uma cópia inativa e sem publicação do rascunho.

Para desenvolver o front-end com atualização automática, mantenha a API no ar em `http://localhost:8080` e execute `npm --prefix frontend ci` e `npm --prefix frontend run dev` usando Node.js 22.12 ou superior na série 22. Abra o endereço localhost exibido pelo Vite. O servidor de desenvolvimento encaminha `/api` para a API e mantém o fluxo de autenticação na mesma origem.

Entre ou crie uma conta, escolha um workspace e crie um workflow. Adicione nós pela biblioteca e arraste uma saída até uma entrada. Selecione um nó para configurar seus valores. Salve o rascunho, valide e publique. Em **Execução e resultados**, escolha um gatilho da versão publicada, informe o payload JSON e execute.

O editor salva o rascunho após um segundo sem alterações. Use **Desfazer** e **Refazer** na barra ou `Ctrl/⌘+Z` e `Ctrl/⌘+Shift+Z` fora dos campos de texto. Em **Versões**, selecione uma publicação para visualizar seu grafo e copiá-la para o rascunho. Em caso de conflito, baixe a cópia local antes de carregar a revisão do servidor.

Selecione um ou mais nós para usar **Copiar**, **Colar** e **Duplicar** pela biblioteca ou pelos atalhos `Ctrl/⌘+C`, `Ctrl/⌘+V` e `Ctrl/⌘+D`. A cópia conserva as conexões internas da seleção. **Organizar** dispõe os nós em colunas por dependência. O gráfico em edição é validado automaticamente após uma pausa, sem gravar uma nova revisão.

Selecione dois ou mais nós e use **Agrupar seleção**. No painel **Grupos**, renomeie, selecione os membros para arrastá-los juntos ou desagrupe. Os grupos acompanham o rascunho e a publicação. Ao copiar os membros de um grupo inteiro, o editor recria o grupo na cópia.

Com o JWT, crie um workflow em `POST /api/v1/workspaces/{workspaceId}/workflows` com `{"name":"Pedidos"}`. Use o caminho retornado no cabeçalho `Location` como base das rotas abaixo.

| Método e caminho | Operação |
| --- | --- |
| `PUT /draft` | Salva `expectedRevision`, `name`, `description` opcional e `definition` com `nodes` e `edges`. |
| `POST /validate` | Valida uma definição enviada no corpo ou o rascunho salvo, quando não há corpo. |
| `POST /publish` | Publica a revisão indicada por `{"expectedRevision":2}`. |
| `GET /versions` | Lista as versões publicadas. |
| `GET /versions/{version}` | Retorna uma versão publicada. |
| `POST /versions/{version}/restore` | Copia a versão para uma nova revisão de rascunho usando `expectedRevision`. |
| `POST /execute` | Executa uma versão publicada com `{"version":1,"triggerId":"start","payload":{"body":{"order":42}}}`. |
| `POST /execute/async` | Enfileira a mesma solicitação e retorna HTTP 202 com o caminho de acompanhamento em `Location`. É a rota usada pelo editor. |
| `GET /executions` | Lista execuções do workflow. |
| `GET /executions/{executionId}` | Retorna o relatório de uma execução. |
| `GET /executions/{executionId}/progress` | Mostra o estado mais recente de cada nó na tentativa atual. |
| `GET /executions/{executionId}/events` | Abre um canal SSE autenticado e envia eventos `progress` com o estado atual da tentativa. |
| `GET /executions/{executionId}/timeline` | Lista os eventos por nó, do mais recente ao mais antigo. Envie `nextBefore` como `before` para ler a página seguinte. |
| `POST /executions/{executionId}/cancel` | Registra um pedido de cancelamento para uma execução assíncrona. |
| `POST /executions/{executionId}/retry` | Enfileira outra execução da mesma versão, com o mesmo gatilho e payload. Retorna HTTP 202 com um novo identificador. |

Exemplo de `definition` para salvar no rascunho.

```json
{
  "nodes": [
    {"id": "start", "type": "manual"},
    {"id": "order", "type": "generate-json", "config": {"value": "{{trigger.body.order}}"}}
  ],
  "edges": [{"source": "start", "sourcePort": "out", "target": "order", "targetPort": "in"}]
}
```

O rascunho inicial tem revisão 1. Cada salvamento incrementa a revisão e um salvamento concorrente desatualizado recebe HTTP 409. A execução acima retorna `42` em `report.nodes.order.outputs.out`. Para execução assíncrona, consulte `Location` até receber `SUCCESS`, `FAILED` ou `CANCELLED`. O worker verifica o cancelamento antes de cada nó. Os relatórios persistem entradas e saídas. Use dados de teste sem segredos.

O editor acompanha o progresso por SSE. Se a conexão cair, ele consulta o estado periodicamente enquanto tenta reconectar. Para abrir o canal com cURL, use `curl -N -H "Authorization: Bearer <token>" -H "Accept: text/event-stream" http://localhost:8080/api/v1/workflows/<workflowId>/executions/<executionId>/events`.

Na execução assíncrona, o worker agenda tarefas por nó. Ramos independentes podem executar em paralelo. Se uma expressão usa a saída ou uma variável criada por outro nó, ligue os nós por um caminho no grafo.

No painel de configuração de um nó, defina o **Timeout**, o **Máximo de tentativas** e a **Espera inicial do retry**. O padrão é 5 segundos e uma tentativa. Os campos correspondem a `policy.timeoutMs`, `policy.maxAttempts` e `policy.initialDelayMs` na definição. Falhas de executor e timeouts podem ser repetidos. O limite de tentativas inclui a tentativa inicial.

Selecione uma execução no histórico para abrir a **Linha do tempo**. **Reexecutar** repete uma execução concluída, com falha ou cancelada enquanto o payload estiver disponível, por até sete dias após o pedido original. A nova execução aponta para a execução de origem.

### Agendamentos

Adicione um **Gatilho agendado**, publique o workflow e abra **Agendamentos**. Defina um intervalo em minutos ou escolha uma recorrência diária, semanal, mensal ou CRON personalizada. O campo de fuso aceita nomes IANA, como `America/Sao_Paulo`. A expressão CRON usa seis campos e inicia com `0` no campo dos segundos.

Os endpoints em `/api/v1/workspaces/{workspaceId}/schedules` permitem listar, criar, editar e excluir agendamentos. O payload do gatilho expõe `{{trigger.scheduleId}}`, `{{trigger.scheduledAt}}` e `{{trigger.timeZone}}`.

### Webhooks

Adicione um **Gatilho webhook**, publique o workflow e abra **Webhooks**. Escolha POST, PUT ou PATCH e uma resposta 200, 202 ou 204. O token é exibido na criação e após uma rotação. Guarde-o no sistema que fará as chamadas.

```bash
curl -X POST "http://localhost:8080/api/v1/webhook-inbox/$FLOWFORGE_WEBHOOK_ID" \
  -H "Content-Type: application/json" \
  -H "X-FlowForge-Webhook-Token: $FLOWFORGE_WEBHOOK_TOKEN" \
  --data-binary '{"order":42}'
```

Para um webhook com HMAC obrigatório, também envie `X-FlowForge-Timestamp` em segundos Unix e `X-FlowForge-Signature` no formato `sha256=<digest hexadecimal>`. Calcule HMAC-SHA256 com o token como chave e a concatenação do timestamp, um ponto e os bytes exatos do corpo como mensagem. A janela do timestamp é de cinco minutos. O endpoint aceita até 60 chamadas por minuto e um objeto JSON de até 64 KiB. O nó expõe o corpo em `{{trigger.body}}`.

### Credenciais

Proprietários e administradores acessam **Credenciais** na página do workspace. O painel permite criar, renomear, substituir valores e excluir credenciais. Os tipos disponíveis são chave de API, token Bearer, autenticação básica, SMTP, PostgreSQL e segredo de webhook. A listagem exibe apenas nome, tipo, versão da chave e data da última alteração.

Para rotacionar a chave do cofre, adicione a nova chave à lista separada por vírgulas, por exemplo `v1=<antiga>,v2=<nova>`, e mude `FLOWFORGE_CREDENTIAL_ACTIVE_KEY` para `v2`. Após reiniciar a API, use **Usar chave ativa** nas credenciais com chave antiga. Retire a chave anterior da configuração apenas depois de recifrar os registros que dependem dela.

As rotas de gestão ficam em `/api/v1/workspaces/{workspaceId}/credentials`. O cofre já armazena os valores, mas os nós de integração ainda não usam essas credenciais.

### Auditoria

Proprietários e administradores acessam **Auditoria** na página do workspace. Os eventos mostram autor, ação, recurso e horário. Publicações incluem o número da versão, e alterações de papel incluem os valores anterior e novo.

Use `GET /api/v1/workspaces/{workspaceId}/audit` para consultar os eventos por API. Os parâmetros opcionais são `category`, `size` e `before`. Use o valor retornado em `nextBefore` para consultar os eventos anteriores.

### Dashboard

Abra **Visão geral** no workspace. O painel mostra workflows publicados e em rascunho, execuções por estado, taxa de sucesso e falha, duração média, workflows mais executados e próximos agendamentos. Proprietários e administradores também veem atividades da auditoria.

Use os filtros de 24 horas, 7, 30 ou 90 dias, ou selecione datas personalizadas. A API `GET /api/v1/workspaces/{workspaceId}/analytics` recebe os instantes `from` (inclusivo) e `to` (exclusivo) em ISO 8601 e o fuso `timeZone`. As taxas consideram execuções com sucesso ou falha. Horários de solicitação determinam a inclusão no período.

## Testes

Execute `mvn -f backend/pom.xml verify` com JDK 21, Maven e Docker em execução. Os testes de integração sobem um contêiner PostgreSQL próprio.

Execute `mvn -f backend/pom.xml -pl core test` para rodar os testes unitários de grafos e execução local. Eles usam Java 21 e Maven e dispensam serviços externos.

Rode `npm --prefix frontend test` para verificar o histórico de edição e a fila de salvamento.
