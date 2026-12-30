package com.computehub.quota;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.kafka.support.Acknowledgment;

import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class QuotaClaimKafkaConsumerTest {
    private final QuotaOrderBatchWriter writer = mock(QuotaOrderBatchWriter.class);
    private final QuotaRepository repository = mock(QuotaRepository.class);
    private final Acknowledgment ack = mock(Acknowledgment.class);
    private final ObjectMapper mapper = new ObjectMapper();
    private final QuotaClaimKafkaConsumer consumer = new QuotaClaimKafkaConsumer(writer, repository, mapper);

    private QuotaClaimEvent event(long id, String tenant) {
        return new QuotaClaimEvent("CH-" + id + "-" + tenant, id, tenant, 1, 123L);
    }

    @Test
    void chunksByPackageAndAcknowledgesOnlyAfterEveryWrite() throws Exception {
        var events = IntStream.range(0, 101).mapToObj(i -> event(9L, "t" + i)).toList();
        var other = event(10L, "different");
        var payloads = new java.util.ArrayList<String>();
        for (var e : events) payloads.add(mapper.writeValueAsString(e));
        payloads.add(1, mapper.writeValueAsString(other));
        consumer.onMessage(payloads, ack);
        var order = inOrder(writer, ack);
        order.verify(writer).persist(events.subList(0, 100));
        order.verify(writer).persist(events.subList(100, 101));
        order.verify(writer).persist(List.of(other));
        order.verify(ack).acknowledge();
        verifyNoMoreInteractions(writer, ack);
    }

    @Test
    void exactDuplicateIsSkippedButNewOrderIsStillWritten() throws Exception {
        var a = event(1, "a");
        var b = event(1, "b");
        var duplicate = new DuplicateKeyException("replay");
        doThrow(duplicate).when(writer).persist(List.of(a, b));
        doThrow(duplicate).when(writer).persist(List.of(a));
        when(repository.findOrderByNo(a.getOrderNo())).thenReturn(Optional.of(
                QuotaClaimOrder.builder().orderNo(a.getOrderNo()).packageId(1L).tenantId("a").quantity(1).build()));
        consumer.onMessage(List.of(mapper.writeValueAsString(a), mapper.writeValueAsString(b)), ack);
        verify(writer).persist(List.of(b));
        verify(ack).acknowledge();
    }

    @Test
    void conflictingOrderOrFailedTransactionDoesNotAcknowledge() throws Exception {
        var e = event(1, "a");
        var messages = List.of(mapper.writeValueAsString(e));
        doThrow(new DuplicateKeyException("collision")).when(writer).persist(List.of(e));
        when(repository.findOrderByNo(e.getOrderNo())).thenReturn(Optional.of(
                QuotaClaimOrder.builder().packageId(1L).tenantId("other").quantity(1).build()));
        assertThrows(DuplicateKeyException.class, () -> consumer.onMessage(messages, ack));
        doThrow(new IllegalStateException("stock")).when(writer).persist(List.of(e));
        assertThrows(IllegalStateException.class, () -> consumer.onMessage(messages, ack));
        verifyNoInteractions(ack);
    }

    @Test
    void malformedBatchCannotPartiallyWriteOrAcknowledge() throws Exception {
        String good = mapper.writeValueAsString(event(1, "ok"));
        assertThrows(com.fasterxml.jackson.core.JsonProcessingException.class,
                () -> consumer.onMessage(List.of(good, "bad-json"), ack));
        verifyNoInteractions(writer, ack);
    }
}
