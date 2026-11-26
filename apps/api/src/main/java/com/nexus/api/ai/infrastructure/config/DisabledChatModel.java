package com.nexus.api.ai.infrastructure.config;

import com.nexus.api.ai.application.service.AiDisabledException;
import com.nexus.api.ai.application.service.ChatModel;
import com.nexus.api.ai.application.service.ChatRequest;
import com.nexus.api.ai.application.service.ChatResult;

/** {@code nexus.ai.provider=none} (the default): nothing leaves the process, every call is refused. */
final class DisabledChatModel implements ChatModel {

    @Override
    public ChatResult chat(ChatRequest request) {
        throw new AiDisabledException();
    }

    @Override
    public String provider() {
        return "none";
    }
}
