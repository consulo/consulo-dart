// Copyright 2000-2024 JetBrains s.r.o. and contributors. Use of this source code is governed by the Apache 2.0 license.
package com.jetbrains.lang.dart.fixes;

import com.jetbrains.lang.dart.DartBundle;
import com.jetbrains.lang.dart.analyzer.DartAnalysisServerService;
import com.jetbrains.lang.dart.analyzer.DartFileInfo;
import com.jetbrains.lang.dart.analyzer.DartFileInfoKt;
import com.jetbrains.lang.dart.analyzer.DartLocalFileInfo;
import com.jetbrains.lang.dart.assists.AssistUtils;
import com.jetbrains.lang.dart.assists.DartSourceEditException;
import consulo.application.ApplicationManager;
import consulo.application.CommonBundle;
import consulo.codeEditor.Editor;
import consulo.document.Document;
import consulo.document.FileDocumentManager;
import consulo.language.editor.FileModificationService;
import consulo.language.editor.inspection.FileModifier;
import consulo.language.editor.inspection.LocalQuickFix;
import consulo.language.editor.inspection.ProblemDescriptor;
import consulo.language.editor.refactoring.util.CommonRefactoringUtil;
import consulo.language.psi.PsiFile;
import consulo.localize.LocalizeValue;
import consulo.module.content.ProjectFileIndex;
import consulo.module.content.ProjectRootManager;
import consulo.project.Project;
import consulo.util.io.FileUtil;
import consulo.util.io.PathUtil;
import consulo.util.lang.StringUtil;
import consulo.virtualFileSystem.VirtualFile;
import consulo.virtualFileSystem.util.VirtualFileUtil;
import org.dartlang.analysis.server.protocol.SourceChange;
import org.dartlang.analysis.server.protocol.SourceEdit;
import org.dartlang.analysis.server.protocol.SourceFileEdit;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.util.Collections;
import java.util.List;

public final class DartQuickFix implements LocalQuickFix, Comparable<LocalQuickFix> {

  private final @NotNull DartQuickFixSet myQuickFixSet;
  private final int myIndex;
  private @Nullable SourceChange mySourceChange;

  public DartQuickFix(final @NotNull DartQuickFixSet quickFixSet, final int index) {
    myIndex = index;
    myQuickFixSet = quickFixSet;
  }

  public @NotNull String getFamilyName() {
    return DartBundle.message("intention.family.name");
  }

  @Override
  public LocalizeValue getName() {
    myQuickFixSet.ensureInitialized();

    if (mySourceChange == null) return LocalizeValue.empty();

    String message = mySourceChange.getMessage();
    return LocalizeValue.of(message);
  }

  @Override
  public int compareTo(final @NotNull LocalQuickFix o) {
    if (o instanceof DartQuickFix) {
      return myIndex - ((DartQuickFix)o).myIndex;
    }
    return 0;
  }

  @Override
  public void applyFix(Project project, ProblemDescriptor descriptor) {
    Editor editor = descriptor.getEditor();
    PsiFile psiFile = descriptor.getFile();
    if (editor == null || psiFile == null) {
      // not sure this can ever happen
      return;
    }

    if (mySourceChange != null) {
      if (!psiFile.isPhysical() && !ApplicationManager.getApplication().isWriteAccessAllowed()) {
        doInvokeForPreview(psiFile, mySourceChange);
        return;
      }

      doInvoke(project, editor, psiFile, mySourceChange, this);
    }
  }

  public static void doInvoke(@NotNull Project project,
                              @NotNull Editor editor,
                              @NotNull PsiFile file,
                              @NotNull SourceChange sourceChange,
                              @Nullable DartQuickFix dartQuickFix) {
    SourceFileEdit fileEdit = sourceChange.getEdits().getFirst();
    String filePathOrUri = fileEdit.getFile();
    DartFileInfo fileInfo = DartFileInfoKt.getDartFileInfo(project, filePathOrUri);
    if (!(fileInfo instanceof DartLocalFileInfo localFileInfo)) return;

    String filePath = localFileInfo.getFilePath();
    final VirtualFile virtualFile;

    // Create the file if it does not exist.
    if (fileEdit.getFileStamp() == -1) {
      try {
        final String directoryPath = PathUtil.getParentPath(filePath);
        if (directoryPath.isEmpty()) throw new IOException("empty folder path");

        final VirtualFile directory = VirtualFileUtil.createDirectoryIfMissing(directoryPath);
        if (directory == null) throw new IOException("failed to create folder " + FileUtil.toSystemDependentName(directoryPath));

        virtualFile = directory.createChildData(sourceChange, PathUtil.getFileName(filePath));
      }
      catch (IOException e) {
        final String message = DartBundle.message("failed.to.create.file.0.1", FileUtil.toSystemDependentName(filePath), e.getMessage());
        CommonRefactoringUtil.showErrorHint(project, editor, message, CommonBundle.getErrorTitle(), null);
        return;
      }
    }
    else {
      virtualFile = localFileInfo.findFile();
    }

    if (virtualFile == null) return;

    if (!FileModificationService.getInstance().prepareVirtualFilesForWrite(project, Collections.singletonList(virtualFile))) return;

    final Document document = FileDocumentManager.getInstance().getDocument(virtualFile);
    if (document == null) return;

    if (dartQuickFix != null) {
      DartAnalysisServerService.getInstance(project).fireBeforeQuickFixInvoked(dartQuickFix, editor, file);
    }

    try {
      AssistUtils.applySourceChange(project, sourceChange, true);
    }
    catch (DartSourceEditException e) {
      CommonRefactoringUtil.showErrorHint(project, editor, e.getMessage(), CommonBundle.getErrorTitle(), null);
    }
  }

  @Override
  public boolean isAvailable(ProblemDescriptor descriptor) {
    Project project = descriptor.getProject();
    Editor editor = descriptor.getEditor();
    PsiFile psiFile = descriptor.getFile();
    if (editor == null || psiFile == null) {
      // not sure this can ever happen
      return false;
    }

    myQuickFixSet.ensureInitialized();

    return mySourceChange != null && isAvailable(project, mySourceChange);
  }

  public static boolean isAvailable(Project project, SourceChange sourceChange) {
    final List<SourceFileEdit> fileEdits = sourceChange.getEdits();
    if (fileEdits.isEmpty()) {
      return false;
    }

    final ProjectFileIndex fileIndex = ProjectRootManager.getInstance(project).getFileIndex();
    for (final SourceFileEdit fileEdit : fileEdits) {
      if (fileEdit.getFileStamp() != -1) {
        final VirtualFile virtualFile = AssistUtils.findVirtualFile(project, fileEdit);
        if (virtualFile == null || !fileIndex.isInContent(virtualFile)) return false;
      }
    }

    return true;
  }

  void setSourceChange(final @Nullable SourceChange sourceChange) {
    mySourceChange = sourceChange;
  }

  @Override
  public boolean startInWriteAction() {
    return true;
  }

  @Override
  public @Nullable FileModifier getFileModifierForPreview(@NotNull PsiFile target) {
    return isPreviewAvailable(target, mySourceChange) ? this : null;
  }

  public static boolean isPreviewAvailable(@NotNull PsiFile target, @Nullable SourceChange sourceChange) {
    if (sourceChange == null) {
      return false;
    }

    String filePathOrUri = sourceChange.getEdits().getFirst().getFile();
    DartFileInfo fileInfo = DartFileInfoKt.getDartFileInfo(target.getProject(), filePathOrUri);

    VirtualFile vFile = target.getOriginalFile().getVirtualFile();
    return vFile != null && fileInfo instanceof DartLocalFileInfo localFileInfo && localFileInfo.getFilePath().equals(vFile.getPath());
  }

  public static void doInvokeForPreview(@NotNull PsiFile psiFile, @NotNull SourceChange sourceChange) {
    assert !psiFile.isPhysical() &&
           !ApplicationManager.getApplication().isWriteAccessAllowed() &&
           isPreviewAvailable(psiFile, sourceChange);

    // #isPreviewAvailable() has checked that sourceChange.getEdits().get(0) modifies _this_ PsiFile, not some other
    Document document = psiFile.getViewProvider().getDocument();
    for (SourceEdit edit : sourceChange.getEdits().getFirst().getEdits()) {
      String replacement = StringUtil.convertLineSeparators(edit.getReplacement());
      int startOffset = edit.getOffset();
      int endOffset = edit.getOffset() + edit.getLength();
      if (endOffset > document.getTextLength()) {
        return; // IDEA-345982
      }
      document.replaceString(startOffset, endOffset, replacement);
    }
  }
}
