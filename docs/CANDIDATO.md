# Candidato interno 0.1.0

Este pacote de fontes é para validação **local**, com dados fictícios, e
não autoriza redistribuição comercial. A licença autoral permanece
indefinida. O artefato não inclui .git, SDK, dependências, executáveis ou
dados de usuários; contém somente os arquivos de código, documentação,
exemplos e testes previstos na lista explícita do empacotador.

## Construir e conferir

Use Python 3 e JDK 17 para construir e testar o ZIP:

    python3 -B scripts/package_candidate.py /tmp/voluntariado-hub-0.1.0-candidate.zip
    python3 -B -m unittest discover -s tests -v

Escolha um destino novo em uma pasta de trabalho confiável; um arquivo existente
não é substituído. As fontes devem ser arquivos regulares sem links simbólicos
ou múltiplos hard links. Cada fonte tem limite de 2 MiB, inclusive se
crescer entre a abertura e a leitura; a validação ocorre antes de criar
o ZIP. O empacotador compara a identidade, o tamanho, os tempos de modificação
e de mudança de metadados, o modo e o número de links antes da abertura e após a
leitura. Também confere o caminho após a leitura: se detectar edição de mesmo
tamanho ou substituição do caminho enquanto o descritor original está aberto,
invalida a operação e não cria o ZIP. Antes de montar o ZIP temporário,
confere novamente todas as fontes coletadas, recusando uma fonte já lida
que foi modificada ou substituída durante a coleta seguinte. Os testes
provocam essas condições com arquivos fictícios e preservam versões externas
e candidatos anteriores. Isso reduz a inclusão de fontes
inconsistentes, mas não é uma garantia atômica contra alterações concorrentes:
monte o candidato em uma árvore estável, sem editores ou outros processos
escrevendo, e confira o manifesto. O ZIP temporário nasce com permissão de no máximo
0600 em POSIX; o empacotador sincroniza a escrita, confere a lista de membros
e o CRC, revalida as fontes e publica apenas o ZIP completo por hard link exclusivo.
Se houver falha, remove o temporário sem apagar um destino preexistente.
O destino deve permitir hard links na mesma pasta; não há fallback que exponha
um arquivo parcial. Os controles de acesso e proteção contra mudanças hostis
na pasta dependem do ambiente. O ZIP usa
ordem fixa, data fixa, permissões consistentes e manifesto SHA-256 dos
arquivos de origem. O verificador gera três ZIPs iguais, inclusive a partir
do código extraído, valida o manifesto e executa os testes de domínio, a
demonstração de console e a prévia real. Para obter o hash do artefato, use
`sha256sum /tmp/voluntariado-hub-0.1.0-candidate.zip`.

## Executar HTTP a partir do pacote extraído

Em uma nova pasta, execute:

    python3 -m zipfile -e /tmp/voluntariado-hub-0.1.0-candidate.zip ./voluntariado-candidato
    cd ./voluntariado-candidato
    mvn --batch-mode --no-transfer-progress test
    mvn --batch-mode --no-transfer-progress package -DskipTests
    python3 -B scripts/check-runtime-versions.py target/voluntariado-hub-demo-0.1.0-SNAPSHOT.jar

Maven precisa das dependências da demonstração Spring; o ZIP não as
redistribui. O CI executa os testes HTTP e examina as versões no JAR real
do pacote extraído. Não se afirma que o binário Maven seja reproduzível
byte a byte nem que sua árvore de dependências esteja integralmente
auditada.

O domínio guarda exclusivamente estado em memória. Voltar à revisão
anterior requer reconstruir as fontes, não criar/restaurar bases de dados.
Reiniciar a aplicação purga o catálogo em memória; não use dados reais.
O servidor é demonstrativo e somente de consulta, sem autenticação
ou persistência. Não publique em rede.
