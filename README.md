# Voluntariado Hub

**Navegação** · [Entrega](#entrega) · [Como executar](#como-executar) · [Demonstração HTTP](#demonstração-http-local-opcional) · [Alocacao automatica por prioridade](#alocacao-automatica-por-prioridade) · [Código e estudo](docs/ENGENHARIA_REVERSA.md)

Primeiro MVP **Java 17** de cadastro de turnos e inscrições de voluntários fictícios, com controle de capacidade. Nenhum dado pessoal real é necessário.

## Entrega

- Criar turno com identificador, nome da ação e capacidade positiva.
- Inscrever voluntários por identificador único dentro do turno.
- Rejeitar inscrição duplicada e terceira pessoa quando restam apenas duas vagas já preenchidas.
- Cancelar uma inscrição, liberando a vaga de forma imediata.
- Transferir inscrições entre turnos de maneira atômica, rejeitando destinos cheios ou duplicados sem perder a vaga de origem.
- Trocar duas inscrições ativas entre turnos, mesmo lotados: `hub.swapEnrollments("manha", "p1", "tarde", "p2")`. A troca não altera a capacidade e só ocorre inteira. Se faltar uma inscrição de origem ou houver duplicidade no destino, nenhuma das duas muda.
- Consultar vagas livres e inscrições por turno.
- Listar turnos com pelo menos o número desejado de vagas livres: `hub.listAvailableShifts(2)` devolve uma lista imutável na ordem de cadastro. Consultar não reserva vagas. Use `hub.listAvailableShifts("Mutirão", 2)` para limitar a consulta ao nome da ação; espaços nas pontas são ignorados e grafias Unicode equivalentes são agrupadas.
- Nomes de ações com Unicode incompleto, separadores de linha/parágrafo ou controles bidirecionais explícitos são rejeitados antes do cadastro, para não trocar caracteres ao exibir os turnos. Nomes compostos apenas por espaços, caracteres de formatação ou marcas combinantes isoladas (inclusive CGJ e seletores de variação) também são recusados. Marcas de acento, espaçamento ou envolvimento acompanhadas por caracteres de base permanecem válidas. Acentos, escrita com ZWNJ e emojis com ZWJ válidos são preservados quando há conteúdo de rótulo. Essa regra não garante uma aparência idêntica em todas as fontes.
- Corrigir a ação vinculada a um turno com `hub.renameAction("manha", "Distribuição")`. O turno mantém o ID, as vagas e as inscrições; as consultas passam a agrupá-lo pela nova ação. A demonstração HTTP continua somente para consulta.
- Ajustar várias capacidades numa única operação Java: `hub.resizeShifts(List.of(new VolunteerHub.CapacityChange("manha", 4), new VolunteerHub.CapacityChange("tarde", 6)))`. O lote admite 1 a 1000 turnos distintos; nenhum é alterado se outro não existir, tiver limite inválido ou ficar abaixo das inscrições atuais. Retorna visões imutáveis na ordem informada, sem cancelar inscrições. Não há persistência nem rota HTTP de escrita.
- Ajustar a capacidade de um turno com `hub.resizeShift("manha", 4)` sem cancelar inscrições. Se o novo limite for menor que o total de inscritos, a operação é rejeitada sem mudar o turno.
- Consultar todos os turnos vinculados a um identificador de voluntário com `shiftsForVolunteer(String)`; resultado imutável na ordem de cadastro, atualizado após cancelamentos e transferências.
- Inscrever automaticamente no primeiro turno com vagas em uma lista de prioridades; valida todos os candidatos antes de alterar qualquer inscrição.
- Simular uma inscrição com `previewFirstAvailable(List<String>, String)` sem ocupar vagas; a confirmação recalcula as regras para evitar usar uma prévia desatualizada.
- Garantir que chamadas concorrentes no mesmo processo não ultrapassem a capacidade.

A API Java `capacityForAction(nome)` soma turnos, capacidade, inscrições e
vagas livres de uma ação pelo nome. Conta inscrições, não pessoas únicas,
e não reserva vagas. Uma ação sem turnos retorna totais zero.
Para planejar todas as ações de uma vez, `hub.capacityByAction()` retorna um
mapa imutável do nome da ação para seus totais, na ordem em que o primeiro
turno de cada ação foi cadastrado. A consulta inclui turnos lotados e não
muda se inscrições forem alteradas depois.

Para observar a capacidade do catálogo inteiro sem divulgar nomes ou IDs,
`hub.capacityOverview()` retorna um único retrato de contagens: turnos totais,
turnos lotados, capacidade, inscrições e vagas livres. Inclui ações lotadas
e conta inscrições, não pessoas distintas; não ocupa ou libera vagas.

Para planejar grupos de tamanho fixo sem escolher participantes ou turnos,
`hub.groupAvailability(3)` conta turnos que comportam pelo menos três vagas,
turnos que não comportam, grupos inteiros teoricamente possíveis e vagas
residuais (soma dos restos da divisão em cada turno). Não reúne vagas de
turnos diferentes para formar um grupo, não reserva nada e não garante
disponibilidade futura. Aceita tamanhos de 1 a 10.000; catálogo vazio retorna zeros.

Para inscrever um grupo no mesmo turno, use
`hub.enrollGroup("manha", List.of("pessoa-ficticia-1", "pessoa-ficticia-2"))`.
Se houver ID inválido, repetido, já inscrito ou não houver vaga para todos,
ninguém do grupo é inscrito. A API aceita de 1 a 10.000 IDs.
Veja os [critérios](docs/specs/inscricao-em-grupo.md).

Para manter um grupo unido e selecionar um turno por prioridade, use
`hub.previewGroupFirstAvailable(List.of("manha", "tarde"), grupo)`
para consultar e `hub.enrollGroupFirstAvailable(List.of("manha", "tarde"), grupo)`
para confirmar. Todos os candidatos precisam existir e nenhum membro pode já
estar inscrito em qualquer candidato. O primeiro turno com vagas suficientes
para **todo** o grupo é escolhido; a confirmação recalcula a disponibilidade
sob o mesmo bloqueio da inscrição e não divide a equipe. Limites: 100 turnos
distintos e 10.000 voluntários distintos; a prévia não reserva vagas.

Para cancelar inscrições de um grupo no mesmo turno, use
`hub.cancelGroup("manha", List.of("pessoa-ficticia-1", "pessoa-ficticia-2"))`.
O cancelamento exige de 1 a 10.000 identificadores distintos, todos com
inscrição ativa naquele turno; caso contrário, nenhuma vaga é liberada.
Inscrições dos mesmos voluntários em outros turnos não são alteradas.

## Arquitetura em execução

```mermaid
flowchart TD
    subgraph entradas["Interfaces"]
        java("Prévia e confirmação individual/grupo Java<br/>examples/PreviaDeInscricao.java")
        http("Consultas GET · filtros únicos e rótulos válidos<br/>VolunteerHttpDemo.java")
    end
    subgraph nucleo["Regras da biblioteca"]
        comandos("Comandos Java · candidatos fora do lock<br/>mutações sob bloqueio · erros sem IDs")
        consultas("Vagas e capacidade<br/>VolunteerHub.java · consultas")
    end
    subgraph memoria["Estado por instância"]
        turnos("Turnos e inscritos em memória<br/>VolunteerHub.java · shifts / Shift")
    end
    subgraph resposta["Visões de leitura"]
        turno("Vagas de um turno<br/>VolunteerHub.java · ShiftView")
        acao("Totais por ação e gerais<br/>VolunteerHub.java · ActionCapacity / CapacityOverview / GroupAvailability")
    end
    java -->|confirma inscrição ou ajusta capacidades em lote| comandos
    java -->|consulta prévia| consultas
    http -->|valida filtros e nomes de ação| consultas
    comandos -->|valida lote inteiro e altera| turnos
    consultas -->|lê sem reservar| turnos
    consultas -->|retorna vagas| turno
    consultas -->|soma capacidades e grupos teóricos| acao

    subgraph candidato["Candidato interno de fontes"]
        fontes("Lista de fontes autorizadas")
        coleta("Leitura limitada, rechecagem e ZIP temporário<br/>scripts/package_candidate.py")
        zip("ZIP reproduzível + manifesto SHA-256")
        fontes -->|valida e coleta| coleta
        coleta -->|cria se estáveis| zip
    end

    classDef entrada fill:#DCECFB,stroke:#587B9A,color:#172C42
    classDef regra fill:#DDF2E6,stroke:#498467,color:#193B2C
    classDef estado fill:#FBE8D7,stroke:#A07146,color:#462D1A
    classDef saida fill:#F7DFE8,stroke:#9B6280,color:#43243A
    class java,http entrada
    class comandos,consultas regra
    class turnos estado
    class turno,acao,zip saida
    class fontes estado
    class coleta regra
    style entradas fill:#F0F7FD,stroke:#587B9A,color:#172C42,rx:12,ry:12
    style nucleo fill:#EFF8F2,stroke:#498467,color:#193B2C,rx:12,ry:12
    style memoria fill:#FFF4E8,stroke:#A07146,color:#462D1A,rx:12,ry:12
    style resposta fill:#FDF1F5,stroke:#9B6280,color:#43243A,rx:12,ry:12
    style candidato fill:#EFF8F2,stroke:#498467,color:#193B2C,rx:12,ry:12
```

Fontes do mapa: [exemplo Java](examples/PreviaDeInscricao.java),
[regras e modelos](src/VolunteerHub.java), [demo HTTP](src/VolunteerHttpDemo.java) e
[empacotador](scripts/package_candidate.py).

O [domínio Java](src/VolunteerHub.java) guarda os turnos em memória por
instância e valida capacidade e duplicidade nas alterações. Prévia não
reserva vaga: a confirmação volta a validar os dados atuais.
A [demo Spring](src/VolunteerHttpDemo.java) inicia com dados fictícios e
expõe consultas a partir da mesma biblioteca, sem rotas de escrita.
Reiniciar o processo não preserva inscrições.

## Como executar

Com o **JDK 17 ou mais recente** (não apenas o ambiente de execução), rode na raiz do clone. Para esta demonstração e os testes de domínio, não é preciso Maven:

```bash
mkdir -p out
javac -Xlint:all -Werror -d out src/VolunteerHub.java test/VolunteerHubTest.java
java -cp out VolunteerHub
java -cp out VolunteerHubTest
```

A primeira execução Java deve imprimir:

```text
manha - Mutirao de arrecadacao: 2 inscritos, 0 vagas livres
```

A execução demonstrativa cria um turno com duas vagas e dois inscritos fictícios; os testes verificam duplicidade, cancelamento, vagas esgotadas, dados inválidos, transferências com rollback e concorrência.


## Alocacao automatica por prioridade

A API em memoria disponibiliza `enrollFirstAvailable(List<String>, String)`. Exemplo em Java 17:

```java
hub.addShift("manha", "Acao A", 1);
hub.addShift("tarde", "Acao B", 2);
hub.enroll("manha", "pessoa-1");
VolunteerHub.ShiftView turno = hub.enrollFirstAvailable(
    List.of("manha", "tarde"), "pessoa-2");
// turno.id() == "tarde"
```

A escolha ocorre na ordem informada, ignora turnos sem vagas e falha sem efeitos parciais em caso de identificadores invalidos, repetidos ou quando o voluntario ja esta inscrito em um turno candidato. A lista de 1 a 100 candidatos é copiada e validada fora do bloqueio da instância, incluindo seu limite real de iteração. A seleção, a verificação de vagas e a inscrição usam o mesmo bloqueio, sem executar código da lista do chamador dentro dele. Não se aplica a bancos de dados ou instâncias distribuídas.

## Conferir disponibilidade antes de inscrever

Depois de compilar com os comandos de **Como executar**, rode o [exemplo
completo](examples/PreviaDeInscricao.java) na raiz do clone:

```bash
java -cp out examples/PreviaDeInscricao.java
```

A prévia indica `manha`. Outra pessoa fictícia então ocupa a única vaga
da manhã, e a inscrição real recalcula a disponibilidade e confirma `tarde`:

```text
Turno na prévia: manha
Turno confirmado: tarde
```

A prévia reutiliza as regras de validação (IDs, duplicatas, inscrições existentes e capacidade), sem alterar a memória. **A prévia não é uma reserva:** outros usuários do mesmo processo podem ocupar a vaga entre consulta e confirmação, portanto o turno escolhido pode mudar ou a confirmação pode falhar. Cada consulta ou confirmação usa uma cópia própria da lista e seleciona candidatos sob o bloqueio da instância. Os testes cobrem essa diferença e a rejeição de listas inválidas sem consumir vagas.

## Limites

O domínio roda em memória e tem uma demonstração no terminal. Já existe uma API Spring Boot local de consulta, descrita abaixo; ela não aceita inscrições nem outras escritas via HTTP. Não é um serviço público com login. Regras de exclusividade valem apenas dentro da mesma instância. Persistência PostgreSQL, autenticação, operação distribuída e interface acessível são etapas futuras. Não cadastre nomes, e-mails ou documentos reais nesse MVP.

## Estado

- [x] Cadastrar ação/turno e capacidade
- [x] Registrar inscrição e cancelamento
- [x] Consultar vagas restantes
- [x] Testar que um turno de 2 vagas impede uma terceira inscrição
- [ ] Persistência e API autenticada

## Candidato interno reproduzível

O empacotador exige fontes regulares sem aliases e limita cada fonte a 2 MiB.
Se detectar mudanças de tamanho, identidade ou metadados durante a leitura
(inclusive uma edição de mesmo tamanho com alteração de metadados), rejeita o
candidato antes de criar o ZIP. Após coletar todas as fontes, revalida cada
caminho e seus metadados para recusar também mudanças detectáveis nas fontes
anteriormente lidas. Execute em uma árvore estável: a rechecagem do conjunto
não substitui um snapshot atômico de toda a árvore. O ZIP temporário nasce com acesso
restrito em POSIX; a lista e o CRC são conferidos e o conjunto é revalidado novamente
antes da publicação exclusiva por hard link. Uma falha de escrita não expõe o
candidato incompleto. O destino deve estar em um sistema de arquivos com suporte
a hard links e em uma pasta confiável.
O [guia do candidato 0.1.0](docs/CANDIDATO.md) explica como gerar três ZIPs
iguais, validar o manifesto, testar os exemplos e as consultas HTTP do
código extraído e voltar à revisão anterior. Não contém binários,
dependências ou dados pessoais e não autoriza redistribuição comercial.

## Documentação técnica

Confira o [roteiro de validação e próximos incrementos](docs/GUIA_DE_VALIDACAO.md) para revisar a implementação e os critérios de qualidade antes de mudanças futuras.

Cadastro, correção e consultas por ação rejeitam caracteres de controle (incluindo quebras de linha, escapes ANSI, separadores de linha/parágrafo Unicode e controles bidirecionais explícitos), sem impedir acentos em português, escrita natural em outros idiomas ou emojis unidos por ZWJ. O catálogo em memória aceita no máximo 1.000 turnos; ao atingir o limite, um novo cadastro falha sem modificar os turnos existentes.

## Código e roteiro de estudo

Como testaria o limite quando a última vaga recebe pedidos quase simultâneos? O [guia de engenharia reversa](docs/ENGENHARIA_REVERSA.md) reúne o mapa dos módulos e uma pergunta técnica baseada no projeto.

Mantido por [João Junior](https://github.com/juniordev830).


## Demonstração HTTP local (opcional)

Com Java 17 e Maven, rode `mvn spring-boot:run` e consulte a disponibilidade
dos turnos fictícios:

```sh
curl 'http://127.0.0.1:8080/api/turnos/disponiveis'
curl --get 'http://127.0.0.1:8080/api/turnos/disponiveis'   --data-urlencode 'acao=Doação de livros' --data-urlencode 'minimo=3'
curl --get 'http://127.0.0.1:8080/api/acoes/capacidade' --data-urlencode 'acao=Doação de livros'
curl 'http://127.0.0.1:8080/api/acoes/resumo'
curl 'http://127.0.0.1:8080/api/turnos/capacidade'
```

`acao` é opcional e corresponde ao nome exato após remover espaços nas pontas, inclusive
espaços inseparáveis copiados de textos. Acentos compostos ou digitados com marcas combinantes são equivalentes, sem ignorar acentos, maiúsculas ou espaços internos. O turno mantém sua grafia, e o resumo usa a grafia do primeiro turno.
`minimo` é inclusivo, aceita 1 a 10000 e assume 1 quando omitido. Um valor explicitamente vazio ou só com espaços é inválido (HTTP 400). A resposta
contém somente o identificador do turno, o nome da ação e os totais de capacidade,
inscritos e vagas. Filtros inválidos retornam HTTP 400. Cada filtro escalar aceita apenas uma
ocorrência: por exemplo, `acao=A&acao=B` é recusado, enquanto
`acao=A%2CB` consulta literalmente a ação `A,B`. A mesma proteção vale
para o resumo paginado e a consulta de capacidade; filtros repetidos não
são concatenados nem interpretados como uma ação diferente.

Em `/api/acoes/capacidade`, `acao` é obrigatório. A resposta totaliza todos
os turnos da ação, inclusive os lotados: `shifts`, `capacity`, `enrolled` e
`available`. Uma ação desconhecida retorna quatro zeros; nenhuma informação
sobre participantes é retornada. Veja a [especificação](docs/specs/capacidade-por-acao-http.md).

`GET /api/acoes/resumo` reúne todas as ações na ordem em que seu primeiro
turno foi cadastrado. Cada item traz `action`, `shifts`, `capacity`,
`enrolled` e `available`, inclusive quando não há vagas. A contagem considera
inscrições, não pessoas distintas, e não inclui identificadores de participantes
ou de turnos. Use `/api/acoes/resumo?minimo=3` para ver ações com pelo menos
três vagas somadas entre seus turnos. O filtro mantém a ordem de cadastro;
omitir o mínimo ou informar zero inclui ações lotadas. A consulta não altera inscrições.

Use `/api/acoes/resumo?ordenar=vagas` para priorizar ações com mais vagas livres.
Em caso de empate, mantém-se a ordem de cadastro. A ordenação é aplicada
após o filtro de mínimo e antes da paginação. Sem o parâmetro, o resumo
continua na ordem de cadastro.

Para consultar o resumo aos poucos, use `/api/acoes/resumo?pagina=2&limite=10`.
A página começa em 1; o limite aceita de 1 a 1.000 ações e é obrigatório
quando houver página. Só informar o limite retorna a primeira página.
O recorte ocorre após o filtro `minimo`, sem alterar a ordem. Páginas
além do resultado retornam uma lista vazia. Sem esses parâmetros,
a resposta continua trazendo a lista completa.

`GET /api/turnos/capacidade` retorna o total geral sem identificar ações,
turnos ou participantes: `shifts`, `fullShifts` (turnos lotados), `capacity`,
`enrolled` (inscrições) e `available`. Para o catálogo vazio retorna cinco
zeros. A consulta é realizada sob o mesmo bloqueio das mutações em memória,
não reserva vagas e não aceita filtros (HTTP 400 se informados). As outras
consultas mantêm seus filtros e formatos.

Use `GET /api/turnos/por-id/{id}` para consultar um turno que já conhece,
mesmo que tenha ficado lotado. A resposta inclui só o resumo e as contagens;
um identificador inválido retorna 400 e um turno não encontrado retorna 404.
A consulta não reserva vaga. Veja a [especificação](docs/specs/consulta-turno-id-http.md).

O Spring Boot inicia por padrão em `127.0.0.1` com carga fictícia apenas em
memória, sem dados pessoais, autenticação, persistência ou operações de escrita.
Não é um servidor para publicação. Rode `mvn test` para exercitar o endpoint
por HTTP em uma porta local temporária. A demonstração Java sem Maven continua
disponível com os comandos acima.

### Dependências e verificação de segurança

O Maven fixa o Tomcat incorporado em **11.0.30** e SnakeYAML em **2.7**.
A [Apache](https://tomcat.apache.org/security-11.html#Fixed_in_Apache_Tomcat_11.0.30)
documenta correções em 11.0.30 (incluindo CVE-2026-137115 e CVE-2026-137599)
para versões anteriores. O
[changelog SnakeYAML](https://github.com/snakeyaml/snakeyaml/blob/master/src/changes/changes.xml)
registra a remoção relacionada ao problema #1115 em 2.7.
Essa atualização não implica que as falhas tenham sido exploradas neste projeto.

O CI mantém os testes de domínio e HTTP e confere as versões efetivamente
incluídas em `BOOT-INF/lib/` no JAR. Para repetir a conferência, com Python 3
e Maven instalados:

```sh
python3 -B -m unittest discover -s tests -v
mvn --batch-mode --no-transfer-progress package
python3 -B scripts/check-runtime-versions.py target/voluntariado-hub-demo-0.1.0-SNAPSHOT.jar
```

O verificador recusa versões ausentes, antigas ou misturadas dos três módulos
Tomcat e de SnakeYAML. Ele não substitui uma auditoria completa de dependências
nem autoriza publicação da demonstração local.



No domínio Java, `transferGroup(origem, destino, ids)` move todas as
inscrições ativas do grupo e retorna um retrato do turno de destino.
Se faltar vaga, alguém não estiver na origem ou já estiver no destino,
nenhuma inscrição é alterada. A operação não cria um endpoint HTTP.

Erros de turno ausente, duplicado ou candidato repetido informam a causa sem copiar os identificadores enviados. A biblioteca não registra esses valores automaticamente; o código chamador ainda deve tratar os identificadores e os snapshots como dados potencialmente sensíveis.
