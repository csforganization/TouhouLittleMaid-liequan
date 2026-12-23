package dev.liequan.smoke.mixin;

import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.implement.QueryMinecraftWikiTool;
import dev.liequan.smoke.LlmSenderProbe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.concurrent.CompletableFuture;

/** Only replace the two outbound Wiki requests, not the child callback or tool continuation. */
@Mixin(QueryMinecraftWikiTool.class)
public abstract class LlmWikiProbeMixin implements LlmSenderProbe.LocalWiki {
    @Inject(method = "fetchWikiSearch", at = @At("HEAD"), cancellable = true, require = 1)
    private void probe$local(String query, String language, CallbackInfoReturnable<CompletableFuture<String>> cir) {
        cir.setReturnValue(LlmSenderProbe.lookup(query));
    }
}
