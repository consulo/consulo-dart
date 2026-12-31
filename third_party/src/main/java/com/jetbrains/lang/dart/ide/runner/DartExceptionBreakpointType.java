// Copyright 2000-2020 JetBrains s.r.o. Use of this source code is governed by the Apache 2.0 license that can be found in the LICENSE file.
package com.jetbrains.lang.dart.ide.runner;

import com.jetbrains.lang.dart.DartBundle;
import consulo.annotation.component.ExtensionImpl;
import consulo.dart.localize.DartLocalize;
import consulo.execution.debug.breakpoint.XBreakpoint;
import consulo.execution.debug.breakpoint.XBreakpointType;
import consulo.execution.debug.breakpoint.ui.XBreakpointCustomPropertiesPanel;
import consulo.execution.debug.event.XTopicBreakpointListener;
import consulo.execution.debug.icon.ExecutionDebugIconGroup;
import consulo.project.Project;
import consulo.ui.Component;
import consulo.ui.RadioGroup;
import consulo.ui.annotation.RequiredUIAccess;
import consulo.ui.image.Image;
import consulo.ui.layout.LabeledLayout;
import consulo.ui.layout.VerticalLayout;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

@ExtensionImpl
public final class DartExceptionBreakpointType
  extends XBreakpointType<XBreakpoint<DartExceptionBreakpointProperties>, DartExceptionBreakpointProperties> {

  public DartExceptionBreakpointType() {
    super("dart-exception", DartBundle.message("breakpoint.type.title.dart.exception.breakpoint"));
  }

  @Override
  public @NotNull Image getEnabledIcon() {
    return ExecutionDebugIconGroup.breakpointBreakpointexception();
  }

  @Override
  public @NotNull Image getDisabledIcon() {
    return ExecutionDebugIconGroup.breakpointBreakpointexceptiondisabled();
  }

  @Override
  public DartExceptionBreakpointProperties createProperties() {
    return new DartExceptionBreakpointProperties();
  }

  @Override
  public String getDisplayText(XBreakpoint<DartExceptionBreakpointProperties> breakpoint) {
    return DartBundle.message("break.on.exceptions");
  }

  @Override
  public XBreakpoint<DartExceptionBreakpointProperties> createDefaultBreakpoint(@NotNull XBreakpointCreator<DartExceptionBreakpointProperties> creator) {
    final XBreakpoint<DartExceptionBreakpointProperties> breakpoint = creator.createBreakpoint(new DartExceptionBreakpointProperties());
    breakpoint.setEnabled(true);
    return breakpoint;
  }

  @Override
  public @Nullable XBreakpointCustomPropertiesPanel<XBreakpoint<DartExceptionBreakpointProperties>> createCustomPropertiesPanel(final @NotNull Project project) {
    return new DartExceptionBreakpointPropertiesPanel(project);
  }

  private static class DartExceptionBreakpointPropertiesPanel
    extends XBreakpointCustomPropertiesPanel<XBreakpoint<DartExceptionBreakpointProperties>> {

    private final Project myProject;
    // whether to break on all exceptions, or on the uncaught ones only
    private RadioGroup<Boolean> myBreakOnAllExceptions;

    DartExceptionBreakpointPropertiesPanel(Project project) {
      myProject = project;
    }

    @Override
    @RequiredUIAccess
    public Component getUIComponent() {
      myBreakOnAllExceptions = RadioGroup.create();

      final VerticalLayout layout = VerticalLayout.create();
      layout.add(myBreakOnAllExceptions.newButton(DartLocalize.radioTextBreakOnUncaughtExceptions(), Boolean.FALSE));
      layout.add(myBreakOnAllExceptions.newButton(DartLocalize.radioTextBreakOnAllExceptions(), Boolean.TRUE));
      return LabeledLayout.create(DartLocalize.borderBreakingPolicy(), layout);
    }

    @Override
    @RequiredUIAccess
    public void saveTo(final @NotNull XBreakpoint<DartExceptionBreakpointProperties> breakpoint) {
      final boolean oldValue = breakpoint.getProperties().isBreakOnAllExceptions();
      final boolean newValue = Boolean.TRUE.equals(myBreakOnAllExceptions.getValue());
      if (oldValue != newValue) {
        breakpoint.getProperties().setBreakOnAllExceptions(newValue);
        // Consulo: the project topic is XTopicBreakpointListener
        final XTopicBreakpointListener publisher = myProject.getMessageBus().syncPublisher(XTopicBreakpointListener.class);
        publisher.breakpointChanged(breakpoint);
      }
    }

    @Override
    @RequiredUIAccess
    public void loadFrom(final @NotNull XBreakpoint<DartExceptionBreakpointProperties> breakpoint) {
      myBreakOnAllExceptions.setValue(breakpoint.getProperties().isBreakOnAllExceptions(), false);
    }
  }
}
