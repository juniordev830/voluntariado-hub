# Capacidade por ação na demonstração HTTP

A demonstração local oferece o mesmo total por ação que o domínio Java já calcula, inclusive para turnos lotados.

## Critérios de aceitação

- `GET /api/acoes/capacidade?acao=...` devolve os campos numéricos `shifts`, `capacity`, `enrolled` e `available`, sem nomes ou identificadores de participantes.
- A ação usa o nome exato, após remover espaços nas pontas. Uma ação ausente do catálogo produz quatro zeros. Parâmetro ausente ou inválido produz HTTP 400.
- Nada é gravado ou alterado por esse endpoint. POST não é aceito, a demonstração mantém os dados fictícios em memória e a configuração local existente não muda.


## Resumo de todas as ações

- `GET /api/acoes/resumo` devolve uma lista JSON na ordem do primeiro turno
  cadastrado de cada ação. Cada item contém só `action`, `shifts`, `capacity`,
  `enrolled` e `available`.
- Inclui ações lotadas; a contagem é de inscrições, não de pessoas distintas.
  Não retorna identificadores de turnos ou participantes.
- Cada consulta lê um retrato do domínio sem alterar inscrições. POST não é aceito.


## Capacidade geral sem identificadores

A consulta Java `capacityOverview()` e a rota `GET /api/turnos/capacidade`
retornam somente `shifts`, `fullShifts`, `capacity`, `enrolled` e `available`.
O catálogo vazio produz zero em todos os campos; a contagem inclui turnos
lotados e registra inscrições, não voluntários distintos. O resultado é um
retrato imutável de uma única leitura sincronizada. Não altera cadastros,
não divulga nomes ou identificadores e não aceita filtros HTTP.
