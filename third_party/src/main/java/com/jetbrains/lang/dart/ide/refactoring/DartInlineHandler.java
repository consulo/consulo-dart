// Copyright 2000-2024 JetBrains s.r.o. and contributors. Use of this source code is governed by the Apache 2.0 license.
package com.jetbrains.lang.dart.ide.refactoring;

import com.jetbrains.lang.dart.ide.refactoring.DartLspRefactoringHelper;
import consulo.annotation.component.ExtensionImpl;
import consulo.application.CommonBundle;
import consulo.language.Language;
import consulo.language.editor.refactoring.inline.InlineActionHandler;
import consulo.application.ApplicationManager;
import consulo.document.Document;
import consulo.codeEditor.Editor;
import consulo.project.Project;
import consulo.virtualFileSystem.VirtualFile;
import consulo.language.psi.PsiDocumentManager;
import consulo.language.psi.PsiElement;
import consulo.language.psi.PsiFile;
import consulo.language.editor.refactoring.localize.RefactoringLocalize;
import consulo.language.editor.refactoring.inline.InlineOptionsDialog;
import consulo.localize.LocalizeValue;
import consulo.language.editor.refactoring.util.CommonRefactoringUtil;
import com.jetbrains.lang.dart.DartBundle;
import com.jetbrains.lang.dart.DartLanguage;
import com.jetbrains.lang.dart.analyzer.DartAnalysisServerService;
import com.jetbrains.lang.dart.analyzer.DartServerData.DartNavigationRegion;
import com.jetbrains.lang.dart.analyzer.DartServerData.DartNavigationTarget;
import com.jetbrains.lang.dart.assists.AssistUtils;
import com.jetbrains.lang.dart.assists.DartSourceEditException;
import com.jetbrains.lang.dart.ide.refactoring.status.RefactoringStatus;
import com.jetbrains.lang.dart.sdk.DartConfigurable;
import org.dartlang.analysis.server.protocol.ElementKind;
import org.dartlang.analysis.server.protocol.SourceChange;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

@ExtensionImpl
public final class DartInlineHandler extends InlineActionHandler {
  @Override
  public boolean canInlineElement(PsiElement element) {
    return false;
  }

  @Override
  public boolean canInlineElementInEditor(PsiElement element, Editor editor) {
    if (editor == null) return false;
    final Project project = element != null ? element.getProject() : editor.getProject();
    if (project != null && DartConfigurable.isLspCodeActionsEnabled(project)) {
      if (element != null) {
        return element.getLanguage() == DartLanguage.INSTANCE;
      }
      final PsiFile file = PsiDocumentManager.getInstance(project).getPsiFile(editor.getDocument());
      return file != null && file.getLanguage() == DartLanguage.INSTANCE;
    }
    final InlineRefactoringContext context = findContext(editor);
    if (context == null) return false;
    final String kind = context.kind;
    return ElementKind.LOCAL_VARIABLE.equals(kind) ||
           ElementKind.METHOD.equals(kind) ||
           ElementKind.FUNCTION.equals(kind) ||
           ElementKind.GETTER.equals(kind) ||
           ElementKind.SETTER.equals(kind);
  }

  @Override
  public void inlineElement(final @NotNull Project project, final @Nullable Editor editor, PsiElement element) {
    if (editor == null) return;
    if (DartConfigurable.isLspCodeActionsEnabled(project)) {
      final PsiFile file = element != null
                           ? element.getContainingFile()
                           : PsiDocumentManager.getInstance(project).getPsiFile(editor.getDocument());
      DartLspRefactoringHelper.performInline(project, editor, file);
      return;
    }

    final InlineRefactoringContext context = findContext(editor);
    if (context == null) return;

    // create refactoring
    final ServerRefactoring refactoring;
    if (ElementKind.LOCAL_VARIABLE.equals(context.kind)) {
      refactoring = new ServerInlineLocalRefactoring(project, context.virtualFile, context.offset, 0);
    }
    else {
      refactoring = new ServerInlineMethodRefactoring(project, context.virtualFile, context.offset, 0);
    }
    // validate initial status
    {
      final RefactoringStatus initialConditions = refactoring.checkInitialConditions();
      if (showMessageIfError(project, editor, initialConditions)) {
        return;
      }
    }
    // configure using dialog
    if (refactoring instanceof ServerInlineMethodRefactoring) {
      new InlineMethodDialog(project, element, (ServerInlineMethodRefactoring)refactoring).showAsync().whenComplete((value, error) -> {
        if (error == null && value != null) {
          applyRefactoring(project, editor, refactoring);
        }
      });
      return;
    }
    applyRefactoring(project, editor, refactoring);
  }

  private static void applyRefactoring(@NotNull Project project, @NotNull Editor editor, @NotNull ServerRefactoring refactoring) {
    // validate final status
    {
      final RefactoringStatus finalConditions = refactoring.checkFinalConditions();
      if (showMessageIfError(project, editor, finalConditions)) {
        return;
      }
    }
    // Apply the change.
    ApplicationManager.getApplication().runWriteAction(() -> {
      final SourceChange change = refactoring.getChange();
      assert change != null;
      try {
        AssistUtils.applySourceChange(project, change, false);
      }
      catch (DartSourceEditException e) {
        CommonRefactoringUtil.showErrorHint(project, editor, e.getMessage(), CommonBundle.getErrorTitle(), null);
      }
    });
  }

  @Override
  public boolean isEnabledForLanguage(Language l) {
    return l == DartLanguage.INSTANCE;
  }

  @Override
  public boolean isEnabledOnElement(PsiElement element, @Nullable Editor editor) {
    return canInlineElementInEditor(element, editor);
  }

  private static @Nullable InlineRefactoringContext findContext(@NotNull Editor editor) {
    // prepare project
    final Project project = editor.getProject();
    if (project == null) {
      return null;
    }
    // prepare files
    final Document document = editor.getDocument();
    final PsiFile psiFile = PsiDocumentManager.getInstance(project).getPsiFile(document);
    if (psiFile == null) {
      return null;
    }
    final VirtualFile virtualFile = psiFile.getVirtualFile();
    // prepare navigation regions
    final int offset = editor.getCaretModel().getOffset();
    final List<DartNavigationRegion> navigationRegions = DartAnalysisServerService.getInstance(project).getNavigation(virtualFile);
    // find the navigation region
    for (DartNavigationRegion region : navigationRegions) {
      if (region.getOffset() <= offset && offset <= region.getOffset() + region.getLength()) {
        final List<DartNavigationTarget> targets = region.getTargets();
        final String kind = targets.getFirst().getKind();
        return new InlineRefactoringContext(virtualFile, offset, kind);
      }
    }
    // fail
    return null;
  }

  public static boolean showMessageIfError(@NotNull Project project, @NotNull Editor editor, final @Nullable RefactoringStatus status) {
    if (status == null) return true;

    if (status.hasError()) {
      final String message = status.getMessage();
      assert message != null;
      CommonRefactoringUtil.showErrorHint(project, editor, message, CommonBundle.getErrorTitle(), null);
      return true;
    }
    return false;
  }
}

class InlineRefactoringContext {
  final VirtualFile virtualFile;
  final String kind;
  final int offset;

  InlineRefactoringContext(VirtualFile virtualFile, int offset, String kind) {
    this.virtualFile = virtualFile;
    this.kind = kind;
    this.offset = offset;
  }
}

class InlineMethodDialog extends InlineOptionsDialog {
  private final ServerInlineMethodRefactoring refactoring;

  protected InlineMethodDialog(Project project, PsiElement element, ServerInlineMethodRefactoring refactoring) {
    super(project, element, RefactoringLocalize.inlineMethodTitle());
    this.refactoring = refactoring;
    myInvokedOnReference = !refactoring.isDeclaration();
  }

  @Override
  protected void doAction() {
    if (!isInlineThisOnly()) {
      refactoring.setInlineAll(true);
      refactoring.setDeleteSource(true);
    }
    closeOKAction();
  }

  @Override
  protected @NotNull LocalizeValue getInlineAllText() {
    return DartBundle.messageValue("radio.inline.all.references.remove.method");
  }

  @Override
  protected @NotNull LocalizeValue getInlineThisText() {
    return DartBundle.messageValue("radio.inline.this.reference.leave.method");
  }

  @Override
  protected @NotNull LocalizeValue getNameLabelText() {
    return DartBundle.messageValue("label.method.0", refactoring.getFullName());
  }

  @Override
  protected boolean hasPreviewButton() {
    return false;
  }

  @Override
  protected boolean isInlineThis() {
    return !refactoring.isDeclaration();
  }
}
