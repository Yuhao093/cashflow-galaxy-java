package com.clashflow.cashflow.demo;

import com.clashflow.cashflow.common.DateTimes;
import com.clashflow.cashflow.config.CashFlowProperties;
import com.clashflow.cashflow.sms.dto.SmsTemplateCreateRequest;
import com.clashflow.cashflow.sms.mapper.SmsRecordMapper;
import com.clashflow.cashflow.sms.service.SmsIngestionService;
import com.clashflow.cashflow.sms.service.SmsTemplateService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 演示数据初始化：只在空的演示库中填充合成模板与合成流水短信，不包含任何真实主体、账号或人员信息。
 */
@Component
@ConditionalOnProperty(name = "cashflow.seed-demo-data", havingValue = "true")
public class DemoDataSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoDataSeeder.class);

    private static final String PATTERN =
            "^【(演示银行[A-C])】尾号(\\d{4})账户(收入|支出)￥([\\d,]+(?:\\.\\d{1,2})?)余额([\\d,]+(?:\\.\\d{1,2})?)$";

    private final SmsTemplateService templateService;
    private final SmsIngestionService ingestionService;
    private final SmsRecordMapper recordMapper;
    private final CashFlowProperties properties;

    public DemoDataSeeder(SmsTemplateService templateService, SmsIngestionService ingestionService,
                          SmsRecordMapper recordMapper, CashFlowProperties properties) {
        this.templateService = templateService;
        this.ingestionService = ingestionService;
        this.recordMapper = recordMapper;
        this.properties = properties;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!properties.isSeedDemoData()) {
            return;
        }
        if (templateService.listAll().isEmpty()) {
            templateService.create(new SmsTemplateCreateRequest("演示-银行短信模板A", "演示银行A",
                    PATTERN, List.of("bank", "tail", "direction", "amount", "balance"), true, 10));
            templateService.create(new SmsTemplateCreateRequest("演示-银行短信模板B", "演示银行B",
                    PATTERN, List.of("bank", "tail", "direction", "amount", "balance"), true, 20));
            log.info("demo seeded: 2 sms templates");
        }
        if (recordMapper.selectCount(null) == 0) {
            List<String[]> sms = List.of(
                    new String[]{"2026-12-15 10:00:00", "【演示银行A】尾号7001账户收入￥12000.00余额88000.00"},
                    new String[]{"2026-12-16 09:30:00", "【演示银行B】尾号7002账户支出￥3500.50余额12500.50"},
                    new String[]{"2026-12-17 14:00:00", "【演示银行A】尾号7001账户支出￥2000.00余额86000.00"},
                    new String[]{"2026-12-18 09:00:00", "【演示银行B】尾号7002账户收入￥4500.25余额17000.75"});
            for (String[] item : sms) {
                ingestionService.ingest(item[1], DateTimes.parseRef(item[0]), "DEMO-SMS");
            }
            log.info("demo seeded: {} mock sms records", sms.size());
        }
    }
}
