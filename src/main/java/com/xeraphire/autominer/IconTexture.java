package com.xeraphire.autominer;

import necesse.gfx.gameTexture.GameTexture;
import necesse.gfx.gameTexture.MergeFunction;

/**
 * Draws an item icon onto a miner body. Necesse 1.4.1 exists with two renderers: the public build edits pixels on
 * GameTexture, while the "new-renderer" beta moved that to GameImage and made GameTexture abstract. Neither API exists in
 * the other build, so a direct call to either one crashes half the players while the game loads its resources.
 */
final class IconTexture {
    private IconTexture() {
    }

    static GameTexture build(String basePath, String iconPath, int iconX, int iconY, int iconSize) {
        try {
            Class<?> imageClass;
            try {
                imageClass = Class.forName("necesse.gfx.gameTexture.GameImage");
            } catch (ClassNotFoundException e) {
                return buildPublic(basePath, iconPath, iconX, iconY, iconSize);
            }
            Object base = imageClass.getMethod("fromFile", String.class).invoke(null, basePath);
            Object icon = imageClass.getMethod("fromFile", String.class).invoke(null, iconPath);
            mergeIcon(imageClass, base, icon, iconX, iconY, iconSize);
            return (GameTexture)imageClass.getMethod("upload").invoke(base);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Could not draw " + iconPath + " onto " + basePath, e);
        }
    }

    private static GameTexture buildPublic(String basePath, String iconPath, int iconX, int iconY, int iconSize) throws ReflectiveOperationException {
        // fromFile returns the shared cached texture, so the icon has to go onto a copy
        Object base = GameTexture.class.getConstructor(GameTexture.class).newInstance(GameTexture.fromFile(basePath, true));
        mergeIcon(GameTexture.class, base, GameTexture.fromFile(iconPath, true), iconX, iconY, iconSize);
        return (GameTexture)GameTexture.class.getMethod("makeFinal").invoke(base);
    }

    private static void mergeIcon(Class<?> imageClass, Object base, Object icon, int iconX, int iconY, int iconSize) throws ReflectiveOperationException {
        Object resized = imageClass.getMethod("resize", int.class, int.class).invoke(icon, iconSize, iconSize);
        imageClass.getMethod("merge", imageClass, int.class, int.class, MergeFunction.class).invoke(base, resized, iconX, iconY, MergeFunction.NORMAL);
    }
}
