# Capacidade por ação na demonstração HTTP

A demonstração local oferece o mesmo total por ação que o domínio Java já calcula, inclusive para turnos lotados.

## Critérios de aceitação

- `GET /api/acoes/capacidade?acao=...` devolve os campos numéricos `shifts`, `capacity`, `enrolled` e `available`, sem nomes ou identificadores de participantes.
- A ação usa o nome exato, após remover espaços nas pontas. Uma ação ausente do catálogo produz quatro zeros. Parâmetro ausente ou inválido produz HTTP 400.
- Nada é gravado ou alterado por esse endpoint. POST não é aceito, a demonstração mantém os dados fictícios em memória e a configuração local existente não muda.
