# Engenharia reversa e estudo — Voluntariado Hub

## Objetivo e fluxo

Cadastro de turnos fictícios com controle de vagas. src/VolunteerHub.java reúne os turnos e controla inscrição e capacidade. A lista de candidatos de prioridade é copiada e validada fora do bloqueio; a seleção e a inscrição usam o mesmo bloqueio das demais alterações. A demonstração HTTP de consulta usa o mesmo domínio. Os testes permitem acompanhar as regras de entrada antes de expandir a interface.

**Tecnologias identificadas** · Java 17, Spring Boot (HTTP local opcional), Python 3 (validação de artefatos).

**Revisão do mapa** · candidato de fontes 0.1.0.

## Mapa do código

| Caminho | Papel de leitura | Símbolos selecionados |
| --- | --- | --- |
| [src/VolunteerHub.java](../src/VolunteerHub.java) | Implementação | `VolunteerHub`, `ShiftView`, `validatedCandidates`, `selectFirstAvailable`, `enroll` |
| [src/VolunteerHttpDemo.java](../src/VolunteerHttpDemo.java) | HTTP local de consulta | `ShiftController`, `demoHub` |
| [scripts/package_candidate.py](../scripts/package_candidate.py) | ZIP de fontes reproduzível, validação de identidade e metadados antes/depois da leitura e rechecagem da lista antes do ZIP | `build`, `read_source`, `same_source`, `FILES` |

## Configuração e referências

Referências: [guia de validação](GUIA_DE_VALIDACAO.md) e [guia do candidato](CANDIDATO.md).

## Roteiro de estudo e desenvolvimento

1. Comece pelo fluxo descrito acima e localize seus pontos de entrada no mapa. Acompanhe uma entrada válida até a transformação ou a resposta.
2. Abra um teste relacionado ao fluxo e descreva qual regra ele protege. Compare o tratamento esperado para entradas válidas, inválidas e nos limites.
3. Ao adicionar uma regra, determine qual módulo controla o dado e cubra o caso nesse nível. Em seguida, confira o efeito no comando, na API ou na interface de entrada.

**Pergunta de entrevista**

Como testaria o limite quando a última vaga recebe pedidos quase simultâneos?

## Testes versionados

Arquivos para começar a leitura dos cenários de teste: [test/VolunteerHubTest.java](../test/VolunteerHubTest.java).

Os comandos e versões de runtime usados no CI ficam em [.github/workflows/ci.yml](../.github/workflows/ci.yml).

[Voltar ao README](../README.md).

### Priorização por grupo

`previewGroupFirstAvailable` e `enrollGroupFirstAvailable` reutilizam o seletor de prioridade e as validações de grupo existentes. As coleções fornecidas são copiadas fora do bloqueio; seleção, verificação de inscrições preexistentes e confirmação ocorrem sob o bloqueio da instância. A prévia retorna um snapshot atual, sem reservas. Não adiciona endpoints HTTP de escrita.

A API Java `resizeShifts(List<CapacityChange>)` copia e valida a lista de alterações fora do monitor, depois valida todos os turnos e seus inscritos no mesmo monitor das demais mutações. Só depois atualiza capacidades e retorna snapshots imutáveis na ordem solicitada. A operação não cancela inscritos; a atomicidade vale somente em memória desta instância, não em processos distintos.

A consulta Java `groupAvailability(int)` percorre o catálogo sob o monitor, usa divisão inteira por turno para contar grupos teóricos e soma restos das divisões. Não combina vagas entre turnos, não identifica participantes nem atribui inscrições; os seis campos numéricos são um retrato imutável da instância.
