package cn.iocoder.yudao.module.tk.controller.open.business;

import cn.iocoder.yudao.framework.apilog.core.annotation.ApiAccessLog;
import cn.iocoder.yudao.framework.tenant.core.aop.TenantIgnore;
import cn.iocoder.yudao.module.tk.framework.openapi.TkBusinessOpenOperation;
import cn.iocoder.yudao.module.tk.framework.openapi.TkOpenApiContext;
import cn.iocoder.yudao.module.tk.framework.openapi.TkOpenApiResponse;
import cn.iocoder.yudao.module.tk.service.tiktokbusiness.TkBusinessOpenOperations;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;

import static cn.iocoder.yudao.module.tk.service.tiktokbusiness.TkBusinessSubmissionService.invalid;
import static cn.iocoder.yudao.module.tk.service.tiktokbusiness.TkBusinessSubmissionService.missing;

@RestController
@TenantIgnore
@RequiredArgsConstructor
@RequestMapping({"/admin-api/tk/open/v1/tiktok-business/connections/{id:bizconn_[0-9a-f]{32}}",
        "/admin-api/tk/open/v2/tiktok-business/connections/{id:bizconn_[0-9a-f]{32}}"})
public class TkOpenTiktokBusinessOperationsController {
    private final TkBusinessOpenOperations service;

    @GetMapping({"/{action:profile|insights|token-info|videos}", "/{group:publish|comments|discovery|spark|tto}/{action}"})
    @ApiAccessLog(enable = false)
    public TkOpenApiResponse<Object> read(@PathVariable("id") String id, @PathVariable Map<String, String> path,
                                          @RequestParam MultiValueMap<String, String> query) {
        Map<String, String> input = flatten(query);
        return TkOpenApiResponse.success(service.read(workspace(input), id, operation(path, false), input));
    }

    @PostMapping(value = {"/{action:disconnect}", "/{group:comments|spark|tto}/{action}"}, consumes = MediaType.APPLICATION_JSON_VALUE)
    @ApiAccessLog(enable = false)
    public TkOpenApiResponse<Object> write(@PathVariable("id") String id, @PathVariable Map<String, String> path,
                                           @RequestParam MultiValueMap<String, String> query,
                                           @RequestHeader(value = "Idempotency-Key", required = false) String key,
                                           @RequestBody JsonNode body) {
        return TkOpenApiResponse.success(service.write(workspaceOnly(query), id, operation(path, true), key, fields(body)));
    }

    @PostMapping(value = "/comments/image", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    @ApiAccessLog(enable = false)
    public TkOpenApiResponse<Object> image(@PathVariable("id") String id, @RequestParam MultiValueMap<String, String> query,
                                           @RequestHeader("Idempotency-Key") String key, @RequestBody byte[] bytes) {
        return TkOpenApiResponse.success(service.image(workspaceOnly(query), id, key, bytes));
    }

    @PostMapping(value = "/tto/link-requests", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ApiAccessLog(enable = false)
    public TkOpenApiResponse<Object> linkRequests(@PathVariable("id") String id, @RequestParam MultiValueMap<String, String> query,
                                                  @RequestBody JsonNode body) {
        return TkOpenApiResponse.success(service.read(workspaceOnly(query), id, TkBusinessOpenOperation.LINK_REQUESTS, fields(body)));
    }

    private static TkBusinessOpenOperation operation(Map<String, String> path, boolean write) {
        String group = path.get("group");
        TkBusinessOpenOperation operation = TkBusinessOpenOperation.find((group == null ? "" : group + "/") + path.get("action"));
        if (operation == null || operation.write != write || operation == TkBusinessOpenOperation.COMMENT_IMAGE
                || operation == TkBusinessOpenOperation.LINK_REQUESTS
                || operation == TkBusinessOpenOperation.JOIN_STATUS) throw missing();
        return operation;
    }

    @PostMapping(value = "/tto/join-status", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ApiAccessLog(enable = false)
    public TkOpenApiResponse<Object> joinStatus(@PathVariable("id") String id, @RequestParam MultiValueMap<String, String> query,
                                                @RequestBody JsonNode body) {
        if (!TkOpenApiContext.isBusinessRelay()) throw missing();
        if (body == null || !body.isObject() || body.size() != 1 || !body.path("officialInviteLink").isTextual()) {
            throw invalid("Only officialInviteLink is accepted");
        }
        return TkOpenApiResponse.success(service.read(workspaceOnly(query), id, TkBusinessOpenOperation.JOIN_STATUS, fields(body)));
    }

    private static Map<String, String> flatten(MultiValueMap<String, String> query) {
        Map<String, String> values = new LinkedHashMap<>();
        query.forEach((key, value) -> {
            if (value.size() != 1) throw invalid("Duplicate query parameter: " + key);
            values.put(key, value.get(0));
        });
        return values;
    }

    private static String workspaceOnly(MultiValueMap<String, String> query) {
        Map<String, String> input = flatten(query);
        String workspace = workspace(input);
        if (!input.isEmpty()) throw invalid("Only workspaceId is accepted in the query for this operation");
        return workspace;
    }

    private static String workspace(Map<String, String> input) {
        String value = input.remove("workspaceId");
        if (TkOpenApiContext.isBusinessRelay()) {
            if (value != null) throw invalid("workspaceId is not supported in v2");
            return null;
        }
        if (value == null) throw invalid("workspaceId is required");
        return value;
    }

    private static Map<String, String> fields(JsonNode body) {
        if (body == null || !body.isObject() || body.size() > 12) throw invalid("Expected a JSON object");
        Map<String, String> input = new LinkedHashMap<>();
        body.fields().forEachRemaining(field -> {
            JsonNode node = field.getValue();
            if (!(node.isTextual() || node.isBoolean() || node.isIntegralNumber()) || node.asText().length() > 2048) {
                throw invalid("Invalid " + field.getKey());
            }
            input.put(field.getKey(), node.asText());
        });
        return input;
    }
}
