package dev.liequan.smoke.mixin;

import com.github.tartaricacid.touhoulittlemaid.network.client.ai.TTSAudioToClientPackageProxy;
import com.github.tartaricacid.touhoulittlemaid.network.message.ai.TTSAudioToClientPackage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Count even messages that the client would later discard (e.g. wrong entity). */
@Mixin(TTSAudioToClientPackageProxy.class)
public abstract class TtsPacketProbeMixin {
    @Inject(method = "handle", at = @At("HEAD"))
    private static void probe$received(TTSAudioToClientPackage message, CallbackInfo ci) throws NoSuchAlgorithmException {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(message.data());
        System.out.println("TLM_TTS received maid=" + message.maidId() + " bytes=" + message.data().length
                + " sha=" + HexFormat.of().formatHex(digest));
    }
}
