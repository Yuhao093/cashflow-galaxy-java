package com.clashflow.cashflow.contract.model;

import com.clashflow.cashflow.config.CashFlowProperties;
import com.fasterxml.jackson.databind.JsonNode;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * OpenAI 兼容多模态合同理解客户端。
 *
 * <p>未配置密钥或模型时不发起远程请求；调用方保留本地文本解析结果并返回明确告警。</p>
 */
@Component
public class ContractVlmClient {

    private static final String SYSTEM_PROMPT = """
            你是合同结构化抽取服务。只输出JSON对象，无法确认的字段返回空字符串或空数组，
            不得编造金额、日期、主体、账号或合同编号。金额仅提取合同正文明确出现的数值。
            JSON结构：{
              "title":"", "party_a":"", "party_b":"", "customer_name":"",
              "contract_no":"", "part_b_account":"", "start_date":"YYYY-MM-DD",
              "end_date":"YYYY-MM-DD", "amount_total":0,
              "items":[{"name":"","amount":0,"due_date":"","bill_type":"receivable|payable","remark":""}]
            }
            """;

    private final CashFlowProperties properties;
    private final RestClient restClient;

    public ContractVlmClient(CashFlowProperties properties) {
        this.properties = properties;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(Duration.ofSeconds(properties.getVlm().getTimeoutSeconds()));
        this.restClient = RestClient.builder().requestFactory(factory).build();
    }

    public boolean ready() {
        CashFlowProperties.Vlm vlm = properties.getVlm();
        return vlm.isEnabled()
                && notBlank(vlm.getBaseUrl())
                && notBlank(vlm.getApiKey())
                && notBlank(vlm.getModel());
    }

    public String extractContract(byte[] fileBytes, String fileName, String fileCategory, Integer maxPages) {
        if (!ready()) {
            throw new IllegalStateException("VLM未启用或缺少base-url/api-key/model配置");
        }
        List<Map<String, Object>> images = encodeImages(fileBytes, fileName, maxPages);
        if (images.isEmpty()) {
            throw new IllegalArgumentException("当前文件没有可发送给VLM的页面图像");
        }

        String prompt = """
                文件分类：%s
                文件名：%s
                提示版本：%s
                请识别合同扫描页、表格和关键条款，并严格按约定JSON输出。
                """.formatted(
                fileCategory == null ? "合同" : fileCategory,
                fileName == null ? "" : fileName,
                properties.getVlm().getPromptVersion());

        List<Object> userContent = new ArrayList<>();
        userContent.add(Map.of("type", "text", "text", prompt));
        userContent.addAll(images);

        Map<String, Object> body = Map.of(
                "model", properties.getVlm().getModel(),
                "temperature", 0,
                "max_tokens", properties.getVlm().getMaxTokens(),
                "response_format", Map.of("type", "json_object"),
                "messages", List.of(
                        Map.of("role", "system", "content", SYSTEM_PROMPT),
                        Map.of("role", "user", "content", userContent)));

        JsonNode response = restClient.post()
                .uri(properties.getVlm().getBaseUrl())
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + properties.getVlm().getApiKey())
                .body(body)
                .retrieve()
                .body(JsonNode.class);

        if (response == null) return "";
        return response.path("choices").path(0).path("message").path("content").asText("");
    }

    private List<Map<String, Object>> encodeImages(byte[] bytes, String fileName, Integer maxPages) {
        String lowerName = fileName == null ? "" : fileName.toLowerCase(Locale.ROOT);
        int limit = Math.max(1, Math.min(
                maxPages == null ? properties.getVlm().getMaxPages() : maxPages,
                properties.getVlm().getMaxPages()));

        try {
            if (lowerName.endsWith(".pdf")) {
                return renderPdfPages(bytes, limit);
            }
            if (lowerName.endsWith(".png") || lowerName.endsWith(".jpg") || lowerName.endsWith(".jpeg")
                    || lowerName.endsWith(".webp")) {
                String mime = lowerName.endsWith(".png") ? "image/png"
                        : lowerName.endsWith(".webp") ? "image/webp" : "image/jpeg";
                return List.of(imageContent(mime, Base64.getEncoder().encodeToString(bytes)));
            }
            return List.of();
        } catch (Exception e) {
            throw new IllegalArgumentException("合同页面转码失败：" + e.getMessage(), e);
        }
    }

    private List<Map<String, Object>> renderPdfPages(byte[] pdfBytes, int maxPages) throws Exception {
        List<Map<String, Object>> result = new ArrayList<>();
        int dpi = Math.max(72, properties.getOcr().getDpi());
        try (PDDocument document = Loader.loadPDF(pdfBytes)) {
            PDFRenderer renderer = new PDFRenderer(document);
            int pages = Math.min(maxPages, document.getNumberOfPages());
            for (int i = 0; i < pages; i++) {
                BufferedImage image = renderer.renderImageWithDPI(i, dpi, ImageType.RGB);
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                ImageIO.write(image, "png", out);
                byte[] encoded = out.toByteArray();
                if (encoded.length > properties.getVlm().getMaxImageBytes()) {
                    continue;
                }
                result.add(imageContent("image/png", Base64.getEncoder().encodeToString(encoded)));
            }
        }
        return result;
    }

    private Map<String, Object> imageContent(String mimeType, String base64) {
        return Map.of(
                "type", "image_url",
                "image_url", Map.of("url", "data:" + mimeType + ";base64," + base64));
    }

    private boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }
}
