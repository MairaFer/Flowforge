# Progresso

## Fase 1 em andamento

- Criados o reator Maven, a API Spring Boot, o Dockerfile, o Compose de API e PostgreSQL e a migration de usuários, sessões, workspaces e membros.
- Implementados cadastro e login com BCrypt, JWT de dez minutos, refresh token rotativo e logout.
- Implementados criação, listagem paginada, consulta, edição e exclusão de workspaces com autorização por associação e papel.
- Adicionados testes de integração com PostgreSQL via Testcontainers para isolamento entre workspaces e detecção de reuso de refresh token.
- Verificações estáticas aprovadas para os 25 arquivos criados, incluindo leitura dos POMs como XML, coordenadas Maven, links locais dos READMEs, espaços ao fim de linhas e marcadores de conflito.
- Verificação de execução pendente. Java, Maven, Docker e PostgreSQL ausentes. WSL indisponível e resolução DNS do Maven Central falhou.
- Implementadas consulta e atualização do nome de exibição, listagem e revogação de sessões e troca de senha com encerramento de todas as sessões.
- Adicionados testes de integração para isolamento do perfil, revogação de sessões por titular e invalidação dos tokens após a troca de senha.
- Configurada verificação Maven e build da imagem da API no GitHub Actions. A primeira execução aguarda publicação das alterações.
- Na retomada, as verificações estáticas passaram nos 28 arquivos. Java, Maven e Docker continuaram indisponíveis, e os testes de integração seguem sem execução local.

- Adicionada a migration V2 para convites e implementadas rotas de listagem, alteração de papel e remoção de membros, além de criação, listagem, aceite e revogação de convites.
- Adicionado cenário de integração para papéis de workspace, convite de uso único, vínculo com o destinatário e revogação. As verificações estáticas passaram nos 33 arquivos. Java, Maven, Docker e PostgreSQL seguem indisponíveis para execução local.
- Adicionada a migration V3 para recuperação de senha e limites de autenticação. A API envia um código por SMTP após o commit, usa Mailpit no Compose, revoga sessões ao redefinir e remove periodicamente dados expirados.
- Adicionados testes de integração para recuperação com SMTP simulado, código de uso único, invalidação de acesso e HTTP 429 após excesso de tentativas. As verificações estáticas passaram nos 40 arquivos e os YAMLs do Compose e do Spring foram analisados com PyYAML. Java, Maven, Docker e PostgreSQL permaneceram indisponíveis. CI, migrations e envio SMTP real aguardam execução.

## Fase 2 em andamento

- Criado o módulo Maven `core` com modelo imutável de grafo e tipos de nó, validação de identificadores, conexões e portas, listas de adjacência, ordenação de Kahn, detecção de ciclos e busca de alcançabilidade.
- Adicionados testes unitários para bifurcação e convergência, conexões por portas distintas, múltiplos gatilhos, grafos inválidos e uma cadeia de 500 nós.
- Verificações estáticas passaram nos 47 arquivos, incluindo o cadastro e as versões dos módulos Maven e os links dos READMEs. JDK, Maven e Docker seguem indisponíveis. O Maven Central continuou sem resolução DNS. A compilação e os testes do grafo aguardam execução.
- Implementados contexto JSON por execução, resolução de expressões por caminhos, registro extensível de executores e execução local de Manual Trigger, Generate JSON, If, Set Variable e Merge.
- Adicionados testes unitários para ambos os caminhos do If, Merge com um ou dois ramos ativos, variáveis e valores tipados, expressões inválidas e seleção de gatilho.
- Verificações estáticas passaram nos 54 arquivos, com leitura dos POMs e conferência das coordenadas dos módulos. `javac`, Maven e Docker seguem indisponíveis. Compilação e JUnit permanecem pendentes.
- Adicionada a migration V4 e integrada a API ao motor. As rotas persistem rascunhos com revisão, validam o grafo, publicam e restauram versões, executam uma versão explícita e consultam histórico por workflow.
- Adicionados testes de integração para revisão desatualizada, publicação repetida, isolamento entre workspaces, execução de versão publicada após edição do rascunho e restauração. Adicionado teste unitário para limite de expansão de expressões.
- Verificações estáticas passaram nos 60 arquivos, incluindo estrutura e dependências do reator Maven. `javac`, Maven, Docker e PostgreSQL local seguem indisponíveis. Compilação, migration V4 e testes continuam pendentes.

## Fase 3 em andamento

- Criado o front-end React com login, cadastro, seleção de workspace e criação de workflow ligados à API.
- Criado editor React Flow com biblioteca pesquisável, arraste e conexão de nós, configuração, zoom, minimapa, salvamento, validação, publicação e execução manual. Posições do canvas são persistidas na definição. O painel inferior consulta execuções e mostra seus resultados por nó.
- Gerado lockfile do npm e configurado build do front-end no GitHub Actions.
- `npm run build` passou com TypeScript estrito e Vite. O preview serviu o HTML e o bundle na raiz e em uma rota interna. O Vite emitiu avisos de diretivas `use client` nas dependências. Java, Maven e Docker permaneceram indisponíveis, então o fluxo com o PostgreSQL e a API aguarda validação ponta a ponta.
- Adicionados salvamento automático com fila por revisão, desfazer e refazer, histórico paginado de publicações, prévia de grafos e restauração pelo editor. Em conflito, o usuário pode baixar a cópia local e recarregar o rascunho do servidor.
- Quatro testes de regressão do estado do editor passaram e foram integrados à CI.
- A checagem TypeScript e o build Vite passaram após as mudanças. As verificações estáticas passaram nos 79 arquivos. O navegador com a API e o PostgreSQL ainda não foi validado ponta a ponta.
- Adicionados copiar, colar, duplicar e organização por dependências. A API de validação aceita definições ainda não salvas e o editor apresenta seus diagnósticos durante a edição.
- Os sete testes do front-end, a checagem TypeScript e o build Vite passaram. As verificações estáticas passaram nos 82 arquivos. Adicionado teste de integração para validar um grafo sem alterar a revisão e rejeitar acesso de outro workspace.
- Adicionado agrupamento visual com seleção, renomeação, remoção e cópia de grupos completos. Os grupos persistem na definição, aparecem na prévia de versões e são restaurados junto ao rascunho.
- Os nove testes do front-end, a checagem TypeScript, o build Vite e as verificações estáticas nos 83 arquivos passaram. Os testes de integração Java para associação inválida, publicação e restauração dos grupos aguardam ambiente com Java, Maven e Docker.

## Fase 4 em andamento

- Adicionada a migration V5 com fila de execuções e outbox. O módulo worker publica eventos no RabbitMQ, executa a versão publicada e grava o relatório antes de confirmar a mensagem. O editor usa o endpoint assíncrono e acompanha o resultado por consulta periódica.
- Configurados Docker Compose para RabbitMQ e worker, build da imagem na CI e cenários de integração para aceite HTTP 202, outbox, entrega pelo broker e deduplicação.
- Os nove testes do front-end, a checagem TypeScript e o build Vite passaram. POMs e YAMLs foram analisados e as verificações estáticas passaram nos 93 arquivos. Java, Maven e Docker seguem indisponíveis, portanto a compilação Java, a migration V5, o broker e os testes de integração aguardam execução.
- Adicionada a migration V6 para controle de execução, cancelamento e eventos por nó. O editor mostra progresso e oferece cancelamento cooperativo. Adicionados testes Java de transições, autorização e cancelamento de uma execução em fila.
- Os nove testes do front-end, a checagem TypeScript e o build Vite passaram. POMs e YAMLs foram analisados e as verificações estáticas passaram nos 95 arquivos. Java, Maven e Docker continuam indisponíveis, então a migration V6 e os testes Java aguardam execução.
- Adicionado SSE autenticado para progresso das execuções. O editor reconecta com backoff e mantém consulta periódica durante desconexões. Adicionados testes do parser SSE e um cenário de integração da API para estado terminal e isolamento entre workspaces.
- Os 12 testes do front-end, a checagem TypeScript, o build Vite e as verificações estáticas nos 99 arquivos passaram. O teste de integração SSE aguarda execução em ambiente Java com Maven e Docker.
- Adicionada a migration V7 com tarefas persistentes por nó. O worker enfileira nós elegíveis, protege resultados contra entregas duplicadas e consolida o relatório após a última tarefa. Adicionados testes Java do contexto por dependências e da convergência de ramos por RabbitMQ.
- Os 12 testes do front-end, a checagem TypeScript e o build Vite passaram. POMs e Compose foram analisados e as verificações estáticas passaram nos 101 arquivos. Java, Maven e Docker continuam indisponíveis, então a migration V7, os testes do motor e a integração com RabbitMQ aguardam execução.
- Adicionada a migration V8 para tentativas por nó. O worker aplica timeout, backoff e jitter, registra eventos de retry e rejeita entregas de tentativas anteriores. As políticas são editáveis e o número da tentativa aparece no progresso do nó.
- Os 12 testes do front-end, a checagem TypeScript e o build Vite passaram. POMs e Compose foram analisados e as verificações estáticas passaram nos 104 arquivos. Java, Maven e Docker seguem indisponíveis, então a migration V8 e os testes Java de timeout, recuperação e entregas antigas aguardam execução.
- Adicionada a migration V9 para reexecução com payload temporário e referência à execução de origem. A API expõe linha do tempo paginada e o editor oferece histórico paginado, inspeção de eventos e reexecução.
- Adicionados testes de integração para paginação, isolamento por workspace, preservação da versão e do payload e rejeição de reexecuções expiradas ou ainda ativas.
- Os 12 testes do front-end, a checagem TypeScript, o build Vite e as verificações estáticas nos 107 arquivos passaram. Um teste em PostgreSQL embutido via PGlite executou V1 a V9 e confirmou o preenchimento retroativo do payload e o vínculo com a execução de origem. Os testes Java e o fluxo completo com RabbitMQ continuam pendentes neste ambiente.

## Fase 5 em andamento

- Adicionada a migration V10 para agendamentos persistentes. A API permite CRUD por workspace, calcula recorrências por intervalo ou CRON em fuso horário e enfileira ocorrências com bloqueio transacional. O editor oferece um gatilho agendado e um painel de agendamentos.
- Adicionados testes Java para horário de verão, validação de CRON, isolamento entre workspaces e despacho concorrente de uma ocorrência.
- Os 12 testes do front-end, a checagem TypeScript, o build Vite e as verificações estáticas nos 114 arquivos passaram. O teste em PostgreSQL embutido aplicou V1 a V10 e verificou a seleção de uma ocorrência vencida, a gravação no outbox e o avanço da próxima execução. O despachante Java, os testes de concorrência e o fluxo com RabbitMQ aguardam execução.
- Adicionada a migration V11 para webhooks e chamadas. Implementados gatilho webhook, painel de endpoints, rotação de token, HMAC opcional, proteção contra repetição de assinatura e limite de corpo e de chamadas aceitas.
- Adicionado cenário Java de integração para assinatura, alteração de payload, replay, isolamento entre workspaces, rotação e limite de requisição.
- Os 12 testes do front-end, a checagem TypeScript, o build Vite e as verificações estáticas nos 120 arquivos passaram. Um teste em PostgreSQL embutido aplicou V1 a V11 e verificou a unicidade da assinatura e o vínculo da chamada com sua execução. Os testes Java e o fluxo real com RabbitMQ aguardam execução.
- Adicionada a migration V12 para credenciais cifradas e eventos de auditoria. Implementados AES-256-GCM, rotação de chave por registro, controle por workspace e painel de credenciais.
- Adicionados testes Java para integridade do conteúdo cifrado, vinculação ao workspace, recifragem, isolamento das rotas e trilha de auditoria.
- Os 12 testes do front-end, a checagem TypeScript, o build Vite e as verificações estáticas nos 127 arquivos passaram. O teste em PostgreSQL embutido aplicou V1 a V12 e verificou as restrições de armazenamento e a preservação da auditoria após exclusão de uma credencial. Java, Maven e Docker seguem indisponíveis para executar os testes do cofre.
- Adicionada a migration V13 para detalhes de auditoria. A trilha passou a registrar operações de workspace, membros, convites, workflows, execuções manuais, agendamentos, webhooks e credenciais. A API e o painel oferecem consulta por categoria e paginação por cursor para proprietários e administradores.
- Adicionados cenários Java de isolamento do painel, filtro, paginação, publicação repetida e alteração de papel.
- Os 12 testes do front-end, a checagem TypeScript, o build Vite e as verificações estáticas nos 132 arquivos passaram. O teste em PostgreSQL embutido aplicou V1 a V13 e verificou valores legados, detalhes de alteração de papel e a consulta filtrada. Os testes de integração Java aguardam ambiente com Maven e Docker.
- Adicionados dashboard do workspace e API de indicadores. O painel usa Recharts com dados agregados do PostgreSQL, aceita presets e datas personalizadas e oferece links para workflows e execuções.
- Adicionados testes para janela de datas e um cenário Java de indicadores e isolamento. A verificação SQL em PostgreSQL embutido confirmou agregação, limite superior exclusivo, separação por workspace e agrupamento por fuso.
- Os 15 testes do front-end, a checagem TypeScript, o build Vite e as verificações estáticas nos 137 arquivos passaram. O cenário Java do endpoint ainda aguarda execução com Maven e Docker.

- Adicionada a migration V14 com ativação, desativação, arquivamento e desarquivamento. A lista oferece busca, filtro por estado e duplicação de rascunhos. As transições são auditadas e o dashboard exibe os totais por estado.
- Os 15 testes do front-end passaram. O PostgreSQL embutido aplicou V1 a V14 e confirmou a atualização de workflows existentes, a busca, a cópia do rascunho e a restrição de estados. O cenário de integração Java do ciclo de vida aguarda execução.

- Adicionada a migration V15 para tags de workflows, edição e filtro por tag e ordenação por nome ou atualização. A lista oferece importação e exportação de rascunhos em formato JSON versionado.
- Os 15 testes do front-end, a checagem TypeScript e o build Vite passaram. O PostgreSQL embutido aplicou V1 a V15 e verificou valores legados, filtro, ordenação, cópia e restrições das tags. Adicionado cenário Java para exportar, reimportar e verificar isolamento por workspace. O cenário aguarda execução.

- Adicionada a galeria de seis templates com download público em `/templates` e criação de rascunhos pelo workspace. Os exemplos usam os executores locais e dados de amostra.
- Os 15 testes anteriores e o novo teste do formato de exportação dos seis exemplos passaram. O TypeScript e o build Vite passaram. As variações com requisições HTTP, envio de notificações, SMTP e serviços locais de demonstração continuam pendentes.
- O servidor Vite respondeu HTTP 200 para `/templates` na porta 5174 e encaminhou a página ao navegador padrão. A API não estava disponível localmente na porta 8080, então a criação de rascunhos pela galeria não foi verificada ponta a ponta.

- O Docker Compose passou a incluir o build do front-end em `localhost:4173`, servido pelo Nginx com fallback para rotas do cliente e proxy `/api` sem buffering para SSE.
- A CI foi configurada para subir o Compose, verificar a rota pública e seus assets, renovar uma sessão pelo proxy, importar e publicar um rascunho, executar o workflow pelo worker e consultar o resultado e o SSE. A execução da CI permanece pendente.
- Os 16 testes do front-end e a checagem TypeScript passaram. Foram verificados os YAMLs, a sintaxe Bash da CI, os caminhos do build e o asset referenciado pelo HTML. O ambiente não tem Docker ou Nginx, então os containers e a configuração em execução ainda aguardam verificação.

- O front-end passou a distinguir indisponibilidade da API, expiração de sessão e erros JSON da aplicação. A tela inicial permite tentar de novo e a galeria pública abre sem consultar a sessão. O Vite reproduziu a recusa de conexão na porta 8080, o cliente classificou a falha e a galeria respondeu HTTP 200.
- A verificação local encontrou Docker, Java e Maven indisponíveis, nenhuma configuração `.env` e nenhum serviço nas portas 8080, 5432 e 5672. A pilha completa segue pendente.

- A API foi compilada com Java 21 e Maven portáteis. O Flyway aplicou V1 a V15 em PostgreSQL 17.12 local, e o endpoint de prontidão respondeu `UP` na porta 8080.
- Um teste HTTP real verificou cadastro, criação de workspace, importação, publicação e execução síncrona de workflow. O proxy Vite na porta 4173 alcançou a API. Os runtimes, os dados e o script de reinício local ficam em `.flowforge-local/`, fora do repositório Git e do contexto Docker.

- O worker foi compilado com `mvn -f backend/pom.xml -pl worker -am -DskipTests package`. Um teste pelo proxy do front-end enfileirou um workflow no RabbitMQ 4.2.9, confirmou `SUCCESS` e a saída gravada pelo worker e recebeu o evento terminal via SSE.
- Após reiniciar os serviços locais, o teste HTTP repetiu a execução com sucesso. Em uma sessão isolada do Edge, o clique em **Executar versão** retornou HTTP 202 e o editor exibiu **Concluído** e a saída esperada.

- Adicionada a configuração de produção com Caddy e HTTPS, SMTP autenticado e volumes de certificados. O modelo de produção renderizado pelo Docker Compose 2.39.4 confirmou que só o gateway publica portas e que o Mailpit fica fora da pilha padrão. `caddy validate` aceitou a configuração. A emissão real do certificado e os testes em hospedagem dependem de servidor, domínio e SMTP.

- Adicionado o modo Cloudflare Tunnel com conector `cloudflared`, token por arquivo e rede dedicada entre o conector e o gateway. O Docker Compose renderizou a pilha com zero portas publicadas e `caddy validate` aceitou a origem HTTP interna. A rota Cloudflare, a renovação de sessão e o SSE pelo domínio público aguardam teste no ambiente de hospedagem.

- Adicionada a demonstração de portfólio com seis workflows, entrada JSON, execução no navegador e link opcional para a aplicação completa. Os 20 testes, o TypeScript e o build passaram. O Edge verificou os dois ramos de um template e a abertura direta da galeria sem chamadas à API.
- O build estático foi publicado no projeto `flowforge-demo` no Cloudflare Pages. O endereço público respondeu HTTP 200, e o Edge verificou os dois ramos e a galeria no site publicado sem chamadas à API. Os oito tags de imagem usados pelo Compose têm suporte a `linux/arm64`. O provisionamento da VM Always Free e o domínio do aplicativo completo dependem de acesso à Oracle e de um domínio na conta Cloudflare.

- Verificação de portfólio no Edge com sessão limpa confirmou acesso público e execução dos dois ramos do exemplo de pedidos, sem chamadas à API. Na pilha local, o editor exibiu nós e conexão, selecionou um nó, executou uma versão pelo worker e reabriu do histórico, após recarregar a página, o relatório persistido da execução concluída.

## Auditoria e refatoração

- Inventariados 157 arquivos-fonte, de configuração e documentação, excluindo artefatos gerados, dependências instaladas e caches locais. O Git e o contexto Docker passaram a ignorar `.wrangler/`. As buscas de referências a ferramentas e de imports Java sem uso aparente não apontaram ocorrências nos arquivos revisados.
- Separadas as telas de autenticação e workspaces da composição das rotas. As ações do workspace compartilham controle de carregamento, erros e bloqueio de submissões concorrentes. A API consulta apenas o identificador do workspace quando precisa verificar a associação, preservando os filtros e bloqueios de autorização.
- Corrigida a leitura da primeira expressão em interpolações adjacentes e aplicado o limite de cadastro por IP antes do cálculo BCrypt. Atualizados Jackson, Log4j, Tomcat, PostgreSQL JDBC, o cliente RabbitMQ e o Netty. As limitações do Spring Framework estão registradas em `KNOWN_ISSUES.md`.
- Passaram 20 testes do front-end, TypeScript, build Vite e 30 testes Java nos três módulos do reator. Em Edge com PostgreSQL isolado, a API e o front-end auditados passaram por cadastro, criação de workspace, importação, carregamento do editor, tags, arquivamento e isolamento entre contas. O teste HTTP confirmou `429` com `Retry-After` no limite de cadastro. A suíte Testcontainers exige Docker.
- O `npm audit` não reportou alertas. A consulta OSV dos 76 componentes empacotados na API e no worker apontou apenas os três avisos do Spring Framework descritos em `KNOWN_ISSUES.md`.
- A API e o worker empacotados após o ajuste do Netty executaram um workflow em um vhost de teste no RabbitMQ e persistiram a saída esperada no PostgreSQL isolado.

## Retomada

Em um ambiente com Java 21 e Maven, rode `mvn -f backend/pom.xml verify` com Docker disponível. Suba o Compose e confira os indicadores, o ciclo de vida, os gatilhos e a importação e exportação de workflows. O próximo incremento pode adicionar executores de integração e serviços locais de demonstração para ampliar os templates.
