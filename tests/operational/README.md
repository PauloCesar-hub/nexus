# Testes operacionais do Nexus

O script cria uma rede Docker descartável com PostgreSQL 16, RabbitMQ 4.1, Redis 7, Mailpit, uma API e um worker. Usa contas sintéticas, portas efêmeras vinculadas a loopback e credenciais aleatórias. A API e o worker têm limite de heap JVM de 512 MiB cada. O laboratório desativa o limite de autenticação por IP para cadastrar as contas sintéticas. Os limites de usuários e organizações continuam ativos. O ensaio de performance mede o uso da API com sessões já abertas.

Requer Python 3.10 ou superior e Docker. O teste de reconexão STOMP também usa Node.js 22 ou superior. Execute a partir da raiz do repositório.

```bash
docker build -t nexus-ops:local apps/api

python3 tests/operational/nexus_ops.py \
  --image nexus-ops:local --revision "$(git rev-parse --short HEAD)" \
  --only performance --output /tmp/nexus-performance.jsonl

python3 tests/operational/nexus_ops.py \
  --image nexus-ops:local --revision "$(git rev-parse --short HEAD)" \
  --only chaos --users 6 --output /tmp/nexus-recovery.jsonl

python3 tests/operational/nexus_ops.py \
  --image nexus-ops:local --revision "$(git rev-parse --short HEAD)" \
  --only soak --users 8 --soak-seconds 7200 --websocket \
  --output /tmp/nexus-soak.jsonl
```

## O que as medições significam

- **Performance.** Cada cliente alterna consultas paginadas de issues com criação de issues protegida por chave de idempotência. A proporção é de aproximadamente 90% de leituras e 10% de escritas. As etapas sem cadência mantêm uma requisição em voo por cliente e as etapas com cadência tentam duas por segundo por cliente. A saída separa sucessos por segundo e por minuto, latências p50, p95 e p99 por tipo de operação e códigos de resposta. O critério usado neste teste é pelo menos 99,9% de sucesso, p95 até 250 ms, p99 até 500 ms, fila drenada em até 30 s e reconciliação entre escritas e eventos. É uma referência do ensaio local. Compare medições com os mesmos parâmetros e recursos.
- **Eventos.** O teste pausa o worker, enfileira uma quantidade conhecida de eventos e mede o tempo até a publicação da outbox e o registro de consumo pelo assinante de notificações. Isso mede o fluxo real PostgreSQL → outbox → RabbitMQ → consumidor. O número é a taxa média de drenagem do lote, incluindo a retomada.
- **Recuperação.** O teste interrompe o RabbitMQ durante novas escritas e durante uma notificação em andamento, mata o worker depois que sua transação fica bloqueada e mata o PostgreSQL enquanto há uma gravação HTTP em andamento. Confere os estados de saúde, a publicação da outbox, o registro de consumo e os efeitos persistidos. Reenvia o mesmo POST com a mesma chave e verifica que a resposta mantém o ID do recurso. A chave pertence à mesma conta e ao mesmo método, caminho e corpo. O teste exige que a operação interrompida aceite a mesma chave em até 30 segundos após a recuperação do banco. Ao comparar com uma versão anterior, use `--postgres-retry-deadline 360` para medir o vencimento da reserva antiga. Para rodar só esse cenário, passe `--faults postgres`.
- **Duração.** O teste sustenta até 30 operações por segundo por duas horas, com 5% de escritas. Renova sessões, abre novas conexões HTTP entre intervalos, testa promoção e rebaixamento de papel e pode reconectar uma sessão STOMP. Amostra RSS, heap ocupado após o último GC observado, threads, descritores, conexões PostgreSQL, backlog e filas RabbitMQ. O volume persistido no banco inclui as issues geradas pelo teste e os registros de idempotência. Crescimento desse estoque e crescimento da fila pendente devem ser avaliados separadamente.

A saída é JSON Lines e o script se recusa a sobrescrever um arquivo existente. As métricas de recursos e profundidade das filas são amostras, então picos entre amostras podem passar despercebidos. Para comparar capacidade, rode o teste de performance sozinho e mantenha as configurações de JVM, Docker e carga. Uma execução sem tendência clara de crescimento de recursos é evidência limitada ao período e à carga observados.
