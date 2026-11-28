package fixture.lineage;

import java.math.BigDecimal;
import java.util.List;
import reactor.core.publisher.Mono;

/**
 * Nested static factories: mappers that call each other with the inner result as the argument, directly, through a
 * local, and as method references in a stream.
 */
public class Ledger {
    public LedgerDto entry(PayEntry entry) {
        return LedgerDto.of(LedgerRecord.of(entry));
    }

    public LedgerDto viaLocal(PayEntry entry) {
        LedgerRecord record = LedgerRecord.of(entry);
        return LedgerDto.of(record);
    }

    public List<LedgerDto> entries(List<PayEntry> entries) {
        return entries.stream().map(LedgerRecord::of).map(LedgerDto::of).toList();
    }

    public Mono<LedgerDto> reactive(PayEntry entry) {
        return Mono.just(entry).map(LedgerRecord::of).map(LedgerDto::of);
    }
}

record PayEntry(long id, String name, BigDecimal salary) {
}

record LedgerRecord(String name, BigDecimal salary) {
    static LedgerRecord of(PayEntry entry) {
        return new LedgerRecord(entry.name(), entry.salary());
    }
}

record LedgerDto(String name, BigDecimal salary) {
    static LedgerDto of(LedgerRecord record) {
        return new LedgerDto(record.name(), record.salary());
    }
}
