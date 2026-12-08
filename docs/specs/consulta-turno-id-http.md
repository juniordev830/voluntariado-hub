# Consulta de um turno no HTTP demonstrativo

O identificador presente na lista de vagas permite acompanhar um turno mesmo
quando ele fica lotado, sem depender do filtro de vagas disponíveis.

- `GET /api/turnos/por-id/{id}` retorna o mesmo resumo de um turno da lista
  (identificador, ação, capacidade, inscrições e vagas), sem dados pessoais.
- Um ID válido e inexistente retorna 404. Um ID inválido retorna 400.
- A consulta usa leitura em memória, só no servidor demonstrativo local.
  Não reserva vaga, não muda inscrições e não cria rota de escrita.
