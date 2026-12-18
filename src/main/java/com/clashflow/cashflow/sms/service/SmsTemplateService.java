package com.clashflow.cashflow.sms.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.clashflow.cashflow.common.BizException;
import com.clashflow.cashflow.sms.dto.SmsTemplateCreateRequest;
import com.clashflow.cashflow.sms.dto.SmsTemplateUpdateRequest;
import com.clashflow.cashflow.sms.dto.SmsTemplateView;
import com.clashflow.cashflow.sms.entity.SmsTemplateRule;
import com.clashflow.cashflow.sms.mapper.SmsTemplateRuleMapper;
import com.clashflow.cashflow.sms.parser.SmsGroupNames;
import com.clashflow.cashflow.sms.parser.SmsTemplate;
import com.clashflow.cashflow.sms.parser.SmsTemplateValidator;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

@Service
public class SmsTemplateService {

    private static final Logger log = LoggerFactory.getLogger(SmsTemplateService.class);

    private final SmsTemplateRuleMapper mapper;
    private final ObjectMapper objectMapper;

    public SmsTemplateService(SmsTemplateRuleMapper mapper, ObjectMapper objectMapper) {
        this.mapper = mapper;
        this.objectMapper = objectMapper;
    }

    public List<SmsTemplateView> listAll() {
        List<SmsTemplateRule> rows = mapper.selectList(new LambdaQueryWrapper<SmsTemplateRule>()
                .orderByAsc(SmsTemplateRule::getSortOrder)
                .orderByAsc(SmsTemplateRule::getId));
        List<SmsTemplateView> views = new ArrayList<>(rows.size());
        for (SmsTemplateRule row : rows) {
            views.add(toView(row));
        }
        return views;
    }

    /**
     * 供解析引擎使用：仅加载启用中的模板，按 sort_order, id 升序。
     */
    public List<SmsTemplate> loadEnabled() {
        List<SmsTemplateRule> rows = mapper.selectList(new LambdaQueryWrapper<SmsTemplateRule>()
                .eq(SmsTemplateRule::getIsEnabled, true)
                .orderByAsc(SmsTemplateRule::getSortOrder)
                .orderByAsc(SmsTemplateRule::getId));
        List<SmsTemplate> templates = new ArrayList<>(rows.size());
        for (SmsTemplateRule row : rows) {
            templates.add(new SmsTemplate(row.getId(), row.getName(), row.getSenderKeyword(),
                    row.getPatternText(), parseGroups(row.getGroupsJson()), true,
                    row.getSortOrder() == null ? 100 : row.getSortOrder()));
        }
        return templates;
    }

    public SmsTemplateView create(SmsTemplateCreateRequest request) {
        List<String> groups = normalizeGroups(request.groups());
        SmsTemplateValidator.validate(request.patternText(), groups);
        SmsTemplateRule entity = new SmsTemplateRule();
        entity.setName(request.name().trim());
        entity.setSenderKeyword(request.senderKeyword() == null ? "" : request.senderKeyword().trim());
        entity.setPatternText(request.patternText().trim());
        entity.setGroupsJson(writeGroups(groups));
        entity.setIsEnabled(request.isEnabled() == null || request.isEnabled());
        entity.setSortOrder(request.sortOrder() == null ? 100 : request.sortOrder());
        try {
            mapper.insert(entity);
        } catch (DuplicateKeyException ex) {
            throw new BizException(400, "模板名称已存在: " + entity.getName());
        }
        return toView(mapper.selectById(entity.getId()));
    }

    public SmsTemplateView update(Long id, SmsTemplateUpdateRequest request) {
        SmsTemplateRule existing = mapper.selectById(id);
        if (existing == null) {
            throw new BizException(404, "模板不存在");
        }
        if (request.patternText() != null || request.groups() != null) {
            String pattern = request.patternText() != null ? request.patternText() : existing.getPatternText();
            List<String> groups = request.groups() != null ? normalizeGroups(request.groups())
                    : parseGroups(existing.getGroupsJson());
            SmsTemplateValidator.validate(pattern, groups);
            existing.setPatternText(pattern.trim());
            existing.setGroupsJson(writeGroups(groups));
        }
        if (request.name() != null) {
            existing.setName(request.name().trim());
        }
        if (request.senderKeyword() != null) {
            existing.setSenderKeyword(request.senderKeyword().trim());
        }
        if (request.isEnabled() != null) {
            existing.setIsEnabled(request.isEnabled());
        }
        if (request.sortOrder() != null) {
            existing.setSortOrder(request.sortOrder());
        }
        try {
            mapper.updateById(existing);
        } catch (DuplicateKeyException ex) {
            throw new BizException(400, "模板名称已存在: " + existing.getName());
        }
        return toView(mapper.selectById(id));
    }

    public void delete(Long id) {
        int rows = mapper.deleteById(id);
        if (rows == 0) {
            throw new BizException(404, "模板不存在");
        }
    }

    private SmsTemplateView toView(SmsTemplateRule row) {
        return new SmsTemplateView(row.getId(), row.getName(), row.getSenderKeyword(), row.getPatternText(),
                parseGroups(row.getGroupsJson()), Boolean.TRUE.equals(row.getIsEnabled()),
                row.getSortOrder() == null ? 100 : row.getSortOrder());
    }

    private List<String> normalizeGroups(List<String> groups) {
        List<String> result = new ArrayList<>();
        if (groups != null) {
            for (String group : groups) {
                if (group == null || group.isBlank()) {
                    continue;
                }
                String name = group.trim();
                result.add(SmsGroupNames.ALIASES.getOrDefault(name, name));
            }
        }
        return result;
    }

    public List<String> parseGroups(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            String cleaned = json.trim();
            // H2 的 JSON 列以带引号的字符串返回，MySQL 返回原始 JSON 文本，两种形态都要兼容
            if (cleaned.startsWith("\"")) {
                cleaned = objectMapper.readValue(cleaned, String.class);
            }
            return objectMapper.readValue(cleaned, new TypeReference<List<String>>() {
            });
        } catch (Exception ex) {
            log.warn("invalid groups_json: {}", json);
            return List.of();
        }
    }

    public String writeGroups(List<String> groups) {
        try {
            return objectMapper.writeValueAsString(groups);
        } catch (Exception ex) {
            throw new BizException(500, "groups 序列化失败");
        }
    }
}
