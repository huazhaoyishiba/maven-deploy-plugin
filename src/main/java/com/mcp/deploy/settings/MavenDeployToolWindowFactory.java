package com.mcp.deploy.settings;

import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.CheckedDisposable;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowFactory;
import com.intellij.ui.content.Content;
import com.intellij.ui.content.ContentFactory;
import org.jetbrains.annotations.NotNull;

import javax.swing.*;
import java.awt.BorderLayout;

/**
 * 注册右侧边栏 Tool Window 面板。
 */
public class MavenDeployToolWindowFactory implements ToolWindowFactory {

    @Override
    public void createToolWindowContent(@NotNull Project project, @NotNull ToolWindow toolWindow) {
        CheckedDisposable lifetime = Disposer.newCheckedDisposable();
        JPanel panel = new JPanel(new BorderLayout());
        Content content = ContentFactory.getInstance().createContent(panel, "", false);
        content.setDisposer(lifetime);
        toolWindow.getContentManager().addContent(content);
        load(project, lifetime, panel);
    }

    private void load(Project project, CheckedDisposable lifetime, JPanel panel) {
        panel.removeAll();
        panel.add(new JLabel("正在读取部署配置…"), BorderLayout.NORTH);
        panel.revalidate();
        panel.repaint();
        new Task.Backgroundable(project, "读取 Maven Deploy 凭据", false) {
            private GlobalDeploySettings settings;

            @Override public void run(@NotNull ProgressIndicator indicator) {
                settings = GlobalDeploySettings.getInstance(project);
            }

            @Override public void onSuccess() {
                if (lifetime.isDisposed()) return;
                panel.removeAll();
                panel.add(new MavenDeployToolWindowPanel(project, lifetime, settings));
                panel.revalidate();
                panel.repaint();
            }

            @Override public void onThrowable(@NotNull Throwable error) {
                if (lifetime.isDisposed()) return;
                panel.removeAll();
                panel.add(new JLabel("读取凭据失败，请检查 IDEA 密码存储设置。"), BorderLayout.NORTH);
                JButton retry = new JButton("重试");
                retry.addActionListener(e -> load(project, lifetime, panel));
                panel.add(retry, BorderLayout.SOUTH);
                panel.revalidate();
                panel.repaint();
            }
        }.queue();
    }
}
