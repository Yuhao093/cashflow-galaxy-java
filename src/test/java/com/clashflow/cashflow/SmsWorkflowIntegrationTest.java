package com.clashflow.cashflow;

import com.clashflow.cashflow.common.DateTimes;
import com.clashflow.cashflow.sms.service.SmsIngestionService;
import com.clashflow.cashflow.sms.service.TemplateGenerationService;
import com.clashflow.cashflow.sms.dto.SmsTemplateGenerateRequest;
import com.clashflow.cashflow.galaxy.service.CashFlowQueries;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import java.time.LocalDateTime;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Isolated synthetic replay; never writes to the MySQL demo or calls remote models. */
@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:sms_replay;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "spring.datasource.username=sa", "spring.datasource.password=", "cashflow.seed-demo-data=true", "cashflow.redis-enabled=false", "cashflow.llm.enabled=false", "spring.flyway.enabled=true"})
class SmsWorkflowIntegrationTest {
    @Autowired JdbcTemplate db;
    @Autowired SmsIngestionService ingestion;
    @Autowired TemplateGenerationService generation;
    @Autowired CashFlowQueries queries;
    private final LocalDateTime at=LocalDateTime.of(2026,3,12,10,30);

    @Test void replayAcross24RegisteredAccountsAndThreeBanks() {
        for (int i=0;i<24;i++) db.update("INSERT INTO accounts(company_full,company_short,bank_name,tail) VALUES(?,?,?,?)", "测试主体"+i,"测试主体"+i,bank(i),""+(8100+i));
        for (int i=0;i<504;i++) {
            int account=i%24;
            String content="【"+bank(account)+"】尾号"+(8100+account)+"账户"+(i%2==0?"收入":"支出")+"￥"+(100+i)+".25余额"+(2000+i)+".00";
            var response=ingestion.ingest(content,at,"DEMO-QA");
            assertEquals(0,response.code(),"replay row "+i+": "+response.message());
        }
        assertEquals(504, db.queryForObject("SELECT COUNT(*) FROM sms_records WHERE tx_date=DATE '2026-03-12'",Integer.class));
        assertEquals(24, db.queryForObject("SELECT COUNT(DISTINCT account_tail) FROM sms_records WHERE tx_date=DATE '2026-03-12'",Integer.class));
        assertEquals(3, db.queryForObject("SELECT COUNT(DISTINCT bank_name) FROM sms_records WHERE tx_date=DATE '2026-03-12'",Integer.class));
        var sample="【演示银行A】尾号8100账户收入￥100.25余额2000.00";
        var duplicate=ingestion.ingest(sample,at,"DEMO-QA");
        assertEquals(Boolean.TRUE,((Map<?,?>)((Map<?,?>)duplicate.data()).get("record")).get("duplicate"));
        assertEquals(504, db.queryForObject("SELECT COUNT(*) FROM sms_monitor_events WHERE sender='DEMO-QA' AND status='success'", Integer.class));
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM sms_monitor_events WHERE original_sms=? AND sender='DEMO-QA'",Integer.class,sample));
        var summary=queries.summary(Map.of("date_from","2026-03-12","date_to","2026-03-12"));
        assertEquals("88515.00",summary.inflow().toPlainString());
        assertEquals("88767.00",summary.outflow().toPlainString());
        assertEquals(2,ingestion.ingest(sample.replace("银行A","银行B"),at,"DEMO-QA").code());
        assertEquals(1,ingestion.ingest("无法识别的演示短信",at,"DEMO-QA").code());
    }
    private String bank(int i) {return "演示银行"+(char)('A'+i%3);}
    @Test void offlineGeneratorRoundTripsFields() {
        var result=generation.generate(new SmsTemplateGenerateRequest("【演示银行A】尾号7001账户收入￥100.25余额2000.00","样例","演示银行A",null));
        assertTrue(result.get("explanation").toString().contains("本地"));
        var parsed=(Map<?,?>)result.get("sample_extract");
        assertEquals("7001",parsed.get("tail"));assertEquals("100.25",parsed.get("amount").toString());assertEquals("in",parsed.get("direction"));
    }
    @Test void localAndOffsetTimestampsMeanTheSameBusinessTime() {
        assertEquals(at,DateTimes.parseRef("2026-03-12T10:30"));
        assertEquals(at,DateTimes.parseRef("2026-03-12T02:30:00.000Z"));
    }
}
