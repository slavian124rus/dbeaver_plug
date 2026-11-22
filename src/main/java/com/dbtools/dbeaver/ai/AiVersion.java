package com.dbtools.dbeaver.ai;

import org.eclipse.core.runtime.Platform;
import org.osgi.framework.Bundle;

/** Версия установленного бандла — для проверки обновлений и диагностики. */
public final class AiVersion {

    public static final String BUNDLE_ID = "com.dbtools.dbeaver.ai";
    private static final String FALLBACK = "1.2.0";

    private AiVersion() {
    }

    public static String current() {
        try {
            Bundle bundle = Platform.getBundle(BUNDLE_ID);
            if (bundle != null && bundle.getVersion() != null) {
                return bundle.getVersion().toString();
            }
        } catch (Throwable ignored) {
            // вне OSGi (тесты) — отдаём константу
        }
        return FALLBACK;
    }
}
