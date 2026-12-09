package cn.iocoder.yudao.module.tk.framework.openapi;

import java.util.Arrays;

public enum TkBusinessOpenOperation {
    PROFILE("profile", "read"), INSIGHTS("insights", "read"), TOKEN_INFO("token-info", "read"),
    READY_VIDEOS("publish/ready-videos", "publish"), HISTORY("publish/history", "publish"),
    SETTINGS("publish/settings", "read"), HASHTAGS("publish/hashtags", "read"),
    LOCATIONS("publish/locations", "read"), VIDEOS("videos", "read"),
    COMMENTS("comments/list", "comments.read"), REPLIES("comments/replies", "comments.read"),
    COMMENT("comments/create", "comments.write", true), REPLY("comments/reply", "comments.write", true),
    LIKE("comments/like", "comments.write", true), HIDE("comments/hide", "comments.write", true),
    DELETE_COMMENT("comments/delete", "comments.write", true), COMMENT_IMAGE("comments/image", "comments.write", true),
    TRENDING("discovery/trending", "read"), KEYWORDS("discovery/keywords", "read"),
    SPARK_STATUS("spark/status", "spark.read"), SPARK_RECOMMEND("spark/recommend", "spark.read"),
    SPARK_SETTING("spark/setting", "spark.write", true), SPARK_AUTHORIZE("spark/authorize", "spark.write", true),
    SPARK_DELETE("spark/delete", "spark.write", true),
    PREREQUISITES("tto/prerequisites", "tto.read"), CAMPAIGNS("tto/campaigns", "tto.read"),
    LINK_REQUESTS("tto/link-requests", "tto.read"), JOIN_STATUS("tto/join-status", "tto.read"),
    JOIN("tto/join", "tto.write", true),
    CONFIRM("tto/confirm", "tto.write", true), DISCONNECT("disconnect", "manage", true);

    public final String path;
    public final String permission;
    public final boolean write;

    TkBusinessOpenOperation(String path, String permission) { this(path, permission, false); }

    TkBusinessOpenOperation(String path, String permission, boolean write) {
        this.path = path;
        this.permission = permission;
        this.write = write;
    }

    public static TkBusinessOpenOperation find(String path) {
        return Arrays.stream(values()).filter(op -> op.path.equals(path)).findFirst().orElse(null);
    }

    public static String permissionFor(String suffix) {
        if (suffix.startsWith("connections/")) {
            int start = suffix.indexOf('/', "connections/".length());
            TkBusinessOpenOperation operation = start < 0 ? null : find(suffix.substring(start + 1));
            if (operation != null) return operation.permission;
        }
        if (suffix.startsWith("auth/sessions")) return "manage";
        return suffix.startsWith("auth/") || "connections".equals(suffix) ? "auth" : "publish";
    }
}
