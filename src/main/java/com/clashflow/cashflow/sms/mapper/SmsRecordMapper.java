package com.clashflow.cashflow.sms.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.clashflow.cashflow.sms.entity.SmsRecord;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

public interface SmsRecordMapper extends BaseMapper<SmsRecord> {

    List<Map<String, Object>> selectTxnRows(@Param("bankName") String bankName,
                                            @Param("accountTail") String accountTail,
                                            @Param("direction") String direction,
                                            @Param("source") String source,
                                            @Param("dateFrom") LocalDate dateFrom,
                                            @Param("dateTo") LocalDate dateTo,
                                            @Param("allowedTails") List<String> allowedTails,
                                            @Param("limit") int limit,
                                            @Param("offset") int offset);

    long countTxnRows(@Param("bankName") String bankName,
                      @Param("accountTail") String accountTail,
                      @Param("direction") String direction,
                      @Param("source") String source,
                      @Param("dateFrom") LocalDate dateFrom,
                      @Param("dateTo") LocalDate dateTo,
                      @Param("allowedTails") List<String> allowedTails);
}
