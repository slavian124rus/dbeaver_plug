package com.dbtools.dbeaver.ai;

import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Platform;
import org.eclipse.core.runtime.Status;
import org.osgi.framework.BundleActivator;
import org.osgi.framework.BundleContext;
import com.dbtools.dbeaver.ai.policy.AiPolicy;

/**
 * Пишет в лог DBeaver одну строку о состоянии плагина при старте.
 * Нужно для диагностики: сразу видно, загрузился ли бандл и нашлась ли политика.
 */
public final class AiActivator implements BundleActivator {

    @Override
    public void start(BundleContext context) {
        try {
            AiService service = AiService.getInstance();
            AiPolicy policy = service.getPolicy();
            String message = policy.isEnabled()
                ? "AI Assistant " + AiVersion.current() + " запущен: модель "
                    + policy.getModel() + ", endpoint " + policy.getEndpoint()
                    + " | источник: " + service.getResolution().source()
                    + " | схема: " + (service.isSendSchema() ? "да" : "нет")
                : "AI Assistant " + AiVersion.current() + " в режиме fail-closed: "
                    + policy.getProblem();
            log(context, IStatus.INFO, message);
        } catch (Throwable t) {
            log(context, IStatus.ERROR, "AI Assistant не запустился: " + t);
        }
    }

    @Override
    public void stop(BundleContext context) {
        // ресурсов нет
    }

    private static void log(BundleContext context, int severity, String message) {
        try {
            Platform.getLog(context.getBundle()).log(
                new Status(severity, context.getBundle().getSymbolicName(), message));
        } catch (Throwable ignored) {
            // логирование не должно ломать запуск
        }
    }
}
