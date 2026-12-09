package cn.iocoder.yudao.module.tk.controller.admin.tiktok;

import cn.iocoder.yudao.framework.apilog.core.annotation.ApiAccessLog;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.tk.service.tiktokbusiness.TkTtoMultipartUpload;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.Data;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import javax.annotation.Resource;
import javax.validation.Valid;
import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotNull;
import javax.validation.constraints.Positive;
import javax.validation.constraints.Size;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

@Tag(name = "管理后台 - TikTok One 本地视频上传")
@RestController
@RequestMapping("/tk/tiktok-business-center/tto/uploads")
@PreAuthorize("@ss.hasPermission('tk:business-publish-center:create')")
@Validated
public class TkTtoUploadController {
    @Resource private TkTtoMultipartUpload uploads;

    @PostMapping
    @Operation(summary = "创建 OSS 分片上传会话")
    @ApiAccessLog(enable = false)
    public CommonResult<TkTtoMultipartUpload.Status> create(@Valid @RequestBody CreateRequest request) {
        return success(uploads.create(request.getBusinessAccountId(), request.getFileName(), request.getFileSize()));
    }

    @PostMapping("/{id}/parts/{partNumber}")
    @Operation(summary = "签发指定分片的短效 PUT 地址")
    @ApiAccessLog(enable = false)
    public CommonResult<String> sign(@PathVariable("id") String id, @PathVariable("partNumber") int partNumber) {
        return success(uploads.sign(id, partNumber));
    }

    @GetMapping("/{id}")
    @Operation(summary = "查询 OSS 已确认分片")
    public CommonResult<TkTtoMultipartUpload.Status> status(@PathVariable("id") String id) {
        return success(uploads.status(id));
    }

    @PostMapping("/{id}/complete")
    @Operation(summary = "校验并合并 OSS 分片")
    public CommonResult<TkTtoMultipartUpload.Status> complete(@PathVariable("id") String id) {
        return success(uploads.complete(id));
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "取消未完成的 OSS 上传")
    public CommonResult<Boolean> cancel(@PathVariable("id") String id) {
        return success(uploads.cancel(id));
    }

    @Data
    public static class CreateRequest {
        @NotNull @Positive private Long businessAccountId;
        @NotBlank @Size(max = 255) private String fileName;
        @NotNull @Positive private Long fileSize;
    }
}
