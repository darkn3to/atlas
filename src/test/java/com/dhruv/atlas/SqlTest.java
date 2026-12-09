package com.dhruv.atlas;

import com.dhruv.atlas.entity.Outbox;
import com.dhruv.atlas.service.TransactionOutboxService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.Optional;

@SpringBootTest
public class SqlTest {
    @Autowired
    TransactionOutboxService transactionOutboxService;

    //@Test
    void test() {
        Optional<Outbox> outboxOptional = transactionOutboxService.claimJob();
    }
}
