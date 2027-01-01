# Guia de validação — Voluntariado Hub

O projeto Java 17 organiza turnos e inscrições **fictícias**, com limite de vagas. O núcleo está em `src/VolunteerHub.java` e os testes em `test/VolunteerHubTest.java`.

## Reprodução

```bash
mkdir -p out
javac -Xlint:all -Werror -d out src/VolunteerHub.java test/VolunteerHubTest.java
java -cp out VolunteerHubTest
```

Execute também a demonstração principal, o exemplo de prévia/confirmação e
a suíte HTTP Spring Boot com dados fictícios, sempre em loopback:

```bash
java -cp out VolunteerHub
java -cp out examples/PreviaDeInscricao.java
mvn --batch-mode --no-transfer-progress test
```

A versão inicial é uma biblioteca em memória: cadastro de ações e turnos,
inscrição e consulta de vagas. O terceiro pedido para um turno de duas
vagas deve falhar sem alterar as inscrições. API autenticada e persistência
foram propostas como evolução, não fazem parte do primeiro incremento.
A demo HTTP tem apenas consultas e perde seu estado ao reiniciar.

## Regressões importantes

- Capacidade exata e excesso de inscrições.
- Reinscrição duplicada, cancelamento e transferência entre turnos.
- Falha de transferência não pode perder a inscrição de origem.
- Concorrência não deve produzir mais inscritos que a capacidade.
- Priorização em grupo: prévia não reserva; confirmação recalcula e inscreve todos no primeiro candidato com vagas suficientes; duplicados, falta de vagas e concorrência preservam atomicidade.
- Priorização automática; cópia de listas fora do bloqueio, limite efetivo de 100 IDs e validação integral antes de inscrição.
- [Pacote candidato](CANDIDATO.md): rejeição de aliases (hard links) e fontes modificadas ou substituídas durante a leitura (inclusive fontes já coletadas, revalidadas antes de criar o ZIP), ZIP privado em POSIX, limpeza após falha de escrita, ZIP determinístico, manifesto, execução Java extraída, testes HTTP e verificação do JAR Spring extraído pelo CI.
- Nomes de ação rejeitam separadores Unicode de linha e parágrafo e todos os controles bidirecionais explícitos antes de cadastrar, renomear ou consultar; acentos e emojis válidos permanecem. A API retorna 400 para esses filtros inválidos. Testar também marcas Unicode isoladas (acentos, marcas espaçadoras, envolventes e suplementares), preservando rótulos com caracteres-base e inscrições existentes.
- Filtros HTTP repetidos retornam 400, inclusive chaves percent-encoded equivalentes, sem confundir uma vírgula literal no nome da ação ou alterar vagas.

## Próximo incremento

Definir persistência, recuperação de falhas e autorização antes de aceitar informações pessoais de voluntários. Não armazenar nomes, telefones ou documentos reais em testes públicos.

A regressão de privacidade verifica erros de turno duplicado, ausente e candidato repetido, inclusive na transferência. As mensagens não reproduzem identificadores e os snapshots e inscrições permanecem inalterados após falhas.
