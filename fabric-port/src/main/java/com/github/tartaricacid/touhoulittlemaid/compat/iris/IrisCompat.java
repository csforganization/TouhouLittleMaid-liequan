package com.github.tartaricacid.touhoulittlemaid.compat.iris;

import net.fabricmc.loader.api.FabricLoader;

import java.lang.reflect.Method;

public class IrisCompat {
    private static final String MOD_ID = "iris";
    private static boolean INSTALLED = false;
    private static Object IRIS_API;
    private static Method IS_RENDERING_SHADOW_PASS;

    public static void init() {
        if (FabricLoader.getInstance().isModLoaded(MOD_ID)) {
            try {
                Class<?> irisApi = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
                IRIS_API = irisApi.getMethod("getInstance").invoke(null);
                IS_RENDERING_SHADOW_PASS = irisApi.getMethod("isRenderingShadowPass");
                // PBRLoader.register();
                INSTALLED = true;
            } catch (Throwable e) {
                IRIS_API = null;
                IS_RENDERING_SHADOW_PASS = null;
                INSTALLED = false;
            }
        }
    }

    public static boolean isInstalled() {
        return INSTALLED;
    }

    public static boolean isRenderingShadow() {
        if (!INSTALLED || IRIS_API == null || IS_RENDERING_SHADOW_PASS == null) {
            return false;
        }
        try {
            return Boolean.TRUE.equals(IS_RENDERING_SHADOW_PASS.invoke(IRIS_API));
        } catch (Throwable e) {
            return false;
        }
    }

/*
    private static class PBRLoader implements PBRTextureLoader<NativeTexture> {
        private static final PBRLoader INSTANCE = new PBRLoader();

        private PBRLoader() {
        }

        @Override
        public void load(NativeTexture texture, ResourceManager resourceManager, PBRTextureConsumer pbrTextureConsumer) {
            var normalTexture = texture.getPBRTextures().get(PBRTextureType.NORMAL);
            if (normalTexture != null) {
                pbrTextureConsumer.acceptNormalTexture(normalTexture);
            }
            var specularTexture = texture.getPBRTextures().get(PBRTextureType.SPECULAR);
            if (specularTexture != null) {
                pbrTextureConsumer.acceptSpecularTexture(specularTexture);
            }
        }

        public static void register() {
            PBRTextureLoaderRegistry.INSTANCE.register(NativeTexture.class, INSTANCE);
        }
    }
*/
}
