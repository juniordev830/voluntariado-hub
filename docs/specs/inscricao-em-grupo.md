# Inscrição de grupo em um turno

- `enrollGroup(turno, ids)` inscreve de 1 a 10.000 identificadores fictícios de uma vez no mesmo turno e devolve sua fotografia depois da alteração.
- IDs passam pelas mesmas regras da inscrição individual. ID repetido no grupo, ID já inscrito, turno inexistente ou vagas insuficientes recusam o grupo inteiro.
- A entrada é consumida de modo limitado antes de bloquear a instância. A validação do turno e das vagas e a efetivação ocorrem sob o mesmo bloqueio, sem reserva antecipada.
- Operações individuais e demonstração HTTP continuam iguais; não há dados reais, persistência nem reservas entre instâncias.
