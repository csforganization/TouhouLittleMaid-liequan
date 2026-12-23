package com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai;

import java.net.URI;

final class ChatEndpoint {
    private ChatEndpoint() {
    }

    static URI parse(String configured) {
        String value = configured == null ? "" : configured.strip();
        // 仅为明确的本机回环地址补 HTTP，不猜测远程站点的协议。
        boolean implicit = !value.contains("://");
        URI uri = URI.create(implicit ? "http://" + value : value);
        String host = uri.getHost();
        if (host == null || uri.getRawUserInfo() != null || uri.getRawFragment() != null
                || uri.getPort() == 0 || uri.getPort() > 65535 || uri.getRawAuthority().endsWith(":")
                || !("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                || implicit && !("127.0.0.1".equals(host) || "localhost".equalsIgnoreCase(host) || "[::1]".equals(host))) {
            throw new IllegalArgumentException("Invalid LLM endpoint");
        }

        // 只扩展标准基础路径，保留完整接口、自定义路径及原始查询参数。
        String path = uri.getRawPath();
        if ("/v1".equals(path) || "/v1/".equals(path)) {
            String query = uri.getRawQuery();
            return uri.resolve("/v1/chat/completions" + (query == null ? "" : "?" + query));
        }
        return uri;
    }
}
