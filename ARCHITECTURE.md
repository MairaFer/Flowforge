# Arquitetura do FlowForge

A API é um monólito modular organizado por domínio. A etapa inicial contém os módulos de autenticação e workspaces. O worker será um processo independente quando a execução distribuída for implementada.

```mermaid
flowchart LR
    Client["Cliente REST"] --> API["API Spring Boot"]
    API --> Auth["Autenticação e sessões"]
    API --> Workspace["Workspaces e permissões"]
    Auth --> DB[("PostgreSQL")]
    Workspace --> DB
```

```mermaid
erDiagram
    USERS ||--o{ REFRESH_TOKENS : "abre sessões"
    USERS ||--o{ WORKSPACE_MEMBERS : participa
    WORKSPACES ||--|{ WORKSPACE_MEMBERS : contém
    WORKSPACES ||--o{ WORKSPACE_INVITATIONS : recebe
    USERS ||--o{ WORKSPACE_INVITATIONS : emite
```

Transações persistem um workspace e seu proprietário em conjunto. As consultas de workspace usam o identificador extraído do JWT e condicionam as mutações à função do membro. A renovação trava a linha do usuário para serializar rotações e revogações concorrentes. O banco guarda o hash do refresh token e registra seu consumo para detectar reuso.

A autenticação verifica se o identificador de sessão do JWT tem um refresh token ativo para o mesmo usuário. O login e a troca de senha também travam a linha do usuário. Ao alterar a senha, a aplicação atualiza o hash e revoga todas as sessões em uma transação. Requisições já autenticadas podem terminar enquanto a revogação é processada.

Alterações de membros e convites travam a linha do workspace e revalidam o papel do autor após o bloqueio. No aceite, a API confere o hash do código, o e-mail do titular e a permissão do emissor. A inclusão do membro e o consumo do convite ocorrem na mesma transação.

A recuperação de senha guarda um hash por usuário e agenda o e-mail após o commit em uma fila SMTP limitada. O aceite consome o código, atualiza a senha e revoga sessões em uma transação com bloqueio na linha do usuário. Contadores atômicos no PostgreSQL aplicam os limites de autenticação entre instâncias da API. Uma tarefa periódica remove códigos, sessões e contadores vencidos.

## Núcleo do motor

O módulo Maven `core` contém o modelo, a validação e a execução local do grafo. O módulo usa Jackson para valores JSON e JUnit nos testes. A API e o futuro worker podem reutilizá-lo.

O grafo identifica cada conexão pela origem, porta de saída, destino e porta de entrada. Duas conexões entre os mesmos nós podem representar dependências distintas se usarem portas diferentes. Gatilhos admitem somente conexões de saída. Um grafo pode ter vários gatilhos e cada nó precisa ser alcançável a partir de pelo menos um deles.

O validador verifica os identificadores e tipos dos nós antes de verificar dependências e portas. Em seguida, indexa as listas de adjacência e calcula o grau de entrada. Kahn usa uma fila FIFO para resolver dependências, com desempate pela ordem fornecida de nós e arestas. Uma busca a partir dos gatilhos identifica nós inalcançáveis e diferencia componentes isolados de nós sem conexão. Um grafo inválido retorna códigos de erro, com o identificador do nó ou a posição da aresta quando aplicável. Um grafo válido fornece ordem topológica e índices imutáveis de entrada e saída.

Para `V` nós e `E` arestas, a indexação, a ordenação e a busca têm custo total esperado de **O(V + E)** em tempo e **O(V + E)** em espaço, considerando operações amortizadas de mapas e conjuntos. O catálogo de tipos é indexado uma vez ao construir o validador.

A execução local escolhe um gatilho e percorre a ordem topológica. Uma aresta transporta dados quando o nó de origem emite pela porta correspondente. O If publica o resultado em uma única porta. O Merge recebe os valores ativos na ordem das portas `left` e `right`, preservando a ordem das arestas em cada porta. Uma falha encerra o processamento dos nós restantes.

Execuções mantêm um contexto JSON com `trigger`, `nodes` e `variables`. Caminhos com pontos podem acessar campos e índices de arrays. Uma expressão que ocupa o valor inteiro preserva seu tipo JSON. Interpolação dentro de texto admite somente valores escalares. O valor resolvido é usado diretamente, sem uma segunda interpretação. Para garantir a disponibilidade de um resultado anterior, modele a dependência no grafo.

O catálogo local registra Manual Trigger, Generate JSON, If, Set Variable e Merge. A interface de cada executor recebe entradas por porta e devolve as saídas emitidas e as alterações de variáveis. O relatório registra estado, duração, entradas, saídas e código de falha por nó.

## Rascunhos, versões e execuções

`workflows` guarda o rascunho JSONB e sua revisão. A publicação valida o grafo e copia a definição e os metadados em `workflow_versions`. A mesma revisão publica a mesma versão. Restaurar uma versão cria uma nova revisão do rascunho. A versão publicada permanece intacta.

A primeira publicação ativa o workflow. A desativação e o arquivamento bloqueiam novas execuções manuais, reexecuções, webhooks e despachos de agendamento. As execuções já aceitas seguem seu ciclo normal. Arquivar também bloqueia alterações no rascunho e novas publicações. Desarquivar retorna o workflow ao estado inativo com seu histórico preservado. A duplicação copia o rascunho para um novo workflow inativo na revisão 1.

Criação, edição, publicação, restauração e execução exigem Owner, Admin ou Editor. As mutações bloqueiam o workspace e confirmam o papel depois do bloqueio para serializar mudanças de permissões. A API registra resultados síncronos em `workflow_executions`, com chave estrangeira para a versão efetivamente executada. As consultas listam metadados com paginação e exigem associação ao workspace. Os relatórios completos ficam na consulta individual.

O corpo das rotas de workflows tem limite de 256 KiB. A definição e o payload serializados têm limite de 128 KiB cada. O motor limita o volume de dados transitando por portas e expandido por expressões. Quando esse limite é excedido, o relatório registra a falha do nó.

## Editor

O front-end usa React, TypeScript estrito, Vite e React Flow. TanStack Query consulta workspaces, workflows, versões e relatórios. O estado editável do canvas fica em memória até o salvamento. O rascunho persiste coordenadas opcionais junto à configuração de cada nó. Definições antigas recebem posições iniciais no cliente.

O token de acesso permanece em memória. O cliente renova a sessão usando o cookie da API. Em desenvolvimento, o proxy Vite encaminha `/api` sem mudar a origem do navegador.

`App.tsx` organiza rotas públicas e sessão. `auth/SignIn.tsx` trata entrada e cadastro. `workspaces/WorkspacesPage.tsx` mantém a listagem, os filtros e as alterações dos workflows do workspace. O editor permanece em `editor/`, com um estado de rascunho próprio e sincronização por revisão. A demo estática compartilha os templates e executa apenas esses exemplos no navegador.

No Compose, o serviço `frontend` publica o build do Vite via Nginx em `localhost:4173`. As rotas do cliente usam o HTML da aplicação, e `/api` segue para o serviço interno `api` na mesma origem. O proxy entrega as respostas da API sem buffering para permitir atualizações SSE. A API também permanece acessível diretamente no loopback para verificações de prontidão e clientes locais.

O editor mantém até 50 operações de edição para desfazer e refazer. Um arraste ou uma sequência de digitação dentro de um campo agrupa as alterações. A fila de salvamento envia uma escrita por vez e usa a revisão reconhecida pelo servidor na escrita anterior. Um HTTP 409 interrompe o salvamento automático e preserva a cópia local. A restauração de uma versão usa o endpoint existente e mantém o estado anterior no histórico local de edição.

Copiar guarda a seleção na memória da instância do editor. Colar recria os nós com novos IDs e remapeia somente as conexões internas. A organização percorre as dependências e posiciona cada nó após o caminho mais longo até ele. Componentes bloqueados por ciclos são exibidos em uma coluna separada para permitir a correção do rascunho.

A validação durante a edição envia a definição atual após 550 ms, cancela pedidos obsoletos e usa o mesmo validador do motor. O endpoint verifica o acesso ao workspace e retorna o diagnóstico sem alterar o rascunho persistido.

Grupos visuais são metadados opcionais da definição JSONB. Cada grupo referencia pelo menos dois nós e cada nó pode pertencer a um grupo. As molduras são calculadas no cliente a partir das posições dos membros. Agrupar e desagrupar são operações no histórico local de edição. O motor usa os nós e as arestas para determinar as dependências de execução.

## Execução assíncrona

O módulo `worker` é um processo independente. A API grava a execução como `QUEUED` e adiciona um evento ao outbox no mesmo commit. O relay do worker seleciona um evento disponível com `FOR UPDATE SKIP LOCKED` e publica apenas o identificador da execução. Confirmações correlacionadas e retornos obrigatórios distinguem um envio aceito de uma rota inexistente.

O consumidor de `workflow.run` carrega a versão publicada, inicializa uma tarefa por nó em `node_tasks` e grava os eventos dos gatilhos no outbox. Os consumidores de `node.run` bloqueiam suas próprias tarefas. Ramos independentes podem executar em paralelo dentro da concorrência do worker. Uma transação grava o resultado de cada nó e libera os próximos nós cujas dependências já terminaram, incluindo dependências ignoradas por uma condição.

O broker pode entregar a mensagem mais de uma vez. O bloqueio e o estado da tarefa permitem ignorar uma entrega duplicada depois de um resultado confirmado. Falhas de publicação usam backoff com jitter. Eventos confirmados que continuam no outbox voltam a ficar elegíveis após 60 segundos. O consumidor só confirma a entrega depois do commit.

Cada tarefa reconstrói o contexto a partir dos seus ancestrais, aplicando variáveis na ordem topológica para tornar determinístico o resultado de um Merge. O agendamento de dependentes e a finalização serializam no registro de controle. Após a última tarefa, o worker grava o relatório agregado e remove os resultados temporários. O editor recebe o estado atual pelo canal SSE, com consultas periódicas durante desconexões. A rota manual síncrona continua disponível.

O worker registra o início do nó em uma transação curta e grava seu estado terminal junto ao resultado. A API exibe `RUNNING` quando as tarefas de uma tentativa já foram inicializadas. Uma recuperação pode registrar um novo início para a mesma tarefa. O progresso apresenta a última transição registrada de cada nó.

O pedido de cancelamento e a conclusão serializam pelo registro de controle. O motor consulta o pedido antes de iniciar cada nó e registra como cancelados os nós restantes quando encontra o pedido. Um nó em execução pode terminar normalmente. Ao aumentar `FLOWFORGE_WORKER_CONCURRENCY`, configure `FLOWFORGE_WORKER_DB_POOL_SIZE` com capacidade para duas conexões por consumidor e uma adicional para o relay.

O canal SSE usa o mesmo JWT da API. A cada atualização, verifica a expiração do JWT, se a sessão continua ativa e se a conta continua no workspace. A API envia um retrato completo do progresso quando a conexão abre e quando os dados mudam. As conexões têm duração máxima de 25 segundos e o servidor limita a 64 conexões por instância. A reconexão recupera o estado atual sem precisar reproduzir eventos antigos. O relatório final continua disponível pela API REST.

O worker aguarda o executor em um pool limitado. No timeout, registra `NODE_TIMEOUT`, interrompe a espera e solicita a interrupção do executor. A política da versão publicada permite de uma a cinco tentativas. Falhas do executor e timeouts podem voltar ao outbox. A espera é sorteada entre metade e o total do intervalo-base exponencial, com teto de 60 segundos.

Cada mensagem identifica o nó e o número da tentativa. Antes de executar, o worker verifica se a tentativa ainda corresponde à tarefa persistida. Ao agendar a seguinte, grava `RETRYING`, o erro e o horário previsto em uma transação. Os dependentes aguardam um resultado terminal.

A linha do tempo consulta os eventos persistidos por identificador decrescente e usa um cursor para consultar páginas anteriores. O histórico de execuções usa a data de solicitação para manter a posição quando o worker inicia um processamento.

A reexecução usa o payload guardado por sete dias, a versão e o gatilho da execução original. A política exige um estado terminal e permissão de edição no workspace. O pedido cria nova execução, controle e outbox no mesmo commit. O payload temporário de reexecução expira separadamente do relatório.

## Agendamentos

Cada agendamento aponta para um gatilho em uma versão publicada. O despachante da API seleciona ocorrências vencidas com `FOR UPDATE SKIP LOCKED`. Registra a execução, seus controles e o evento no outbox e, na mesma transação, grava a próxima ocorrência. Outra instância pode processar outro agendamento ou aguardar a próxima rodada.

Intervalos contam minutos decorridos. Expressões CRON são avaliadas no fuso do agendamento e armazenam a próxima ocorrência como um instante. Após uma indisponibilidade, o despachante enfileira uma ocorrência vencida e calcula a próxima a partir do horário atual, sem reproduzir todas as ocorrências perdidas.

## Webhooks

O endpoint guarda o hash do token e aponta para um gatilho em uma versão publicada. A API verifica as credenciais antes e depois de adquirir o bloqueio do endpoint para respeitar rotações e desativações concorrentes. Quando o HMAC está ativo, o token apresentado também autentica o timestamp e os bytes recebidos. A combinação de endpoint e assinatura impede aceitar a mesma assinatura duas vezes.

A recepção limita o corpo antes da decodificação e serializa a contagem de chamadas aceitas na última janela de 60 segundos. A execução, o outbox e o registro da chamada são gravados na mesma transação. Os registros de chamadas guardam o horário e o identificador da execução e expiram em lotes após sete dias.

## Cofre de credenciais

O cofre armazena o documento de configuração cifrado com AES-256-GCM. Cada gravação gera um nonce aleatório de 12 bytes. A autenticação do conteúdo vincula o valor cifrado ao workspace, à credencial, ao tipo e ao identificador da chave. As chaves vêm de configuração externa. Ao rotacionar o registro, a API abre o conteúdo com sua chave de origem e recifra com a chave ativa.

Proprietários e administradores gerenciam o cofre. As operações retornam metadados e cada alteração gera um evento de auditoria na mesma transação. A trilha guarda identificadores, ação e horário.

## Auditoria

A trilha do workspace registra alterações de configuração, papéis, convites, workflows, execuções manuais, agendamentos, webhooks e credenciais. Cada ação e seu evento compartilham a mesma transação. Uma publicação idempotente retorna a versão anterior sem registrar uma segunda publicação. O campo `details` recebe apenas dados tipados pelo serviço, como versão ou papéis.

Proprietários e administradores consultam a trilha por categoria e cursor. A consulta vincula cada evento ao workspace e confirma a função do solicitante antes de incluir autor e recurso na resposta.

## Indicadores

O dashboard agrega workflows, execuções e agendamentos do workspace no PostgreSQL. Uma transação de leitura com snapshot consistente reúne os indicadores. O período filtra execuções pela data de solicitação e as taxas consideram apenas sucessos e falhas. A duração média usa os horários de início e fim das mesmas execuções.

A série usa intervalos horários em UTC para janelas de até 48 horas e dias no fuso escolhido para janelas maiores. A API inclui intervalos sem ocorrências com contagem zero. Os gráficos e as datas do painel são exibidos no fuso do navegador, e os agendamentos mostram seu próprio fuso. A atividade recente reutiliza a autorização da trilha de auditoria.
