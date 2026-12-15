// Copyright 2000-2024 JetBrains s.r.o. and contributors. Use of this source code is governed by the Apache 2.0 license.
package com.jetbrains.lang.dart.assists;

import consulo.localize.LocalizeValue;
import java.util.concurrent.CompletableFuture;
import consulo.application.AllIcons;
import consulo.language.editor.FileModificationService;
import consulo.ui.image.Image;
import consulo.language.editor.completion.lookup.LookupElement;
import consulo.language.editor.completion.lookup.LookupElementBuilder;
import consulo.language.editor.completion.lookup.LookupElementPresentation;
import consulo.language.editor.completion.lookup.LookupElementRenderer;
import consulo.language.editor.template.TemplateBuilderFactory;
import consulo.language.editor.template.TemplateBuilder;
import consulo.navigation.OpenFileDescriptorFactory;
import consulo.dart.compat.ConstantNode;
import consulo.undoRedo.CommandProcessor;
import consulo.document.Document;
import consulo.codeEditor.Editor;
import consulo.codeEditor.ScrollType;
import consulo.document.FileDocumentManager;
import consulo.fileEditor.FileEditor;
import consulo.fileEditor.FileEditorManager;
import consulo.navigation.OpenFileDescriptor;
import consulo.fileEditor.TextEditor;
import consulo.project.Project;
import consulo.module.content.ProjectRootManager;

import consulo.document.util.TextRange;
import consulo.util.lang.StringUtil;
import consulo.virtualFileSystem.VirtualFile;
import consulo.language.psi.PsiDocumentManager;
import consulo.language.psi.PsiFile;
import consulo.language.psi.PsiManager;
import consulo.util.collection.ContainerUtil;
import com.jetbrains.lang.dart.DartBundle;
import com.jetbrains.lang.dart.analyzer.DartAnalysisServerService;
import com.jetbrains.lang.dart.analyzer.DartFileInfo;
import com.jetbrains.lang.dart.analyzer.DartFileInfoKt;
import com.jetbrains.lang.dart.analyzer.DartLocalFileInfo;
import org.dartlang.analysis.server.protocol.*;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.util.*;

public final class AssistUtils {
  /**
   * @return {@code true} if file contents changed, {@code false} otherwise
   */
  public static boolean applyFileEdit(final @NotNull Project project, final @NotNull SourceFileEdit fileEdit) {
    final VirtualFile file = findVirtualFile(project, fileEdit);
    final Document document = file == null ? null : FileDocumentManager.getInstance().getDocument(file);
    if (document == null) return false;

    final long initialModStamp = document.getModificationStamp();
    applySourceEdits(project, file, document, fileEdit.getEdits(), Collections.emptySet());
    return document.getModificationStamp() != initialModStamp;
  }

  public static void applySourceChange(final @NotNull Project project,
                                       final @NotNull SourceChange sourceChange,
                                       final boolean withLinkedEdits) throws DartSourceEditException {
    applySourceChange(project, sourceChange, withLinkedEdits, Collections.emptySet());
  }

  public static void applySourceChange(final @NotNull Project project,
                                       final @NotNull SourceChange sourceChange,
                                       final boolean withLinkedEdits,
                                       final @NotNull Set<String> excludedIds) throws DartSourceEditException {
    final Map<VirtualFile, SourceFileEdit> changeMap = getContentFilesChanges(project, sourceChange, excludedIds);
    // ensure not read-only
    {
      final Set<VirtualFile> files = changeMap.keySet();
      final boolean okToWrite = FileModificationService.getInstance().prepareVirtualFilesForWrite(project, files);
      if (!okToWrite) {
        return;
      }
    }

    // do apply the change
    String message = sourceChange.getMessage();
    CommandProcessor.getInstance().executeCommand(project, () -> {
      final ChangeTarget linkedEditTarget = withLinkedEdits ? findChangeTarget(project, sourceChange) : null;
      List<SourceEditInfo> sourceEditInfos = null;

      for (Map.Entry<VirtualFile, SourceFileEdit> entry : changeMap.entrySet()) {
        final VirtualFile file = entry.getKey();
        final SourceFileEdit fileEdit = entry.getValue();
        final Document document = FileDocumentManager.getInstance().getDocument(file);
        if (document != null) {
          final List<SourceEditInfo> infos = applySourceEdits(project, file, document, fileEdit.getEdits(), excludedIds);

          if (linkedEditTarget != null && linkedEditTarget.virtualFile.equals(file)) {
            sourceEditInfos = infos;
          }
        }
      }

      if (withLinkedEdits) {
        if (sourceEditInfos != null) {
          runLinkedEdits(project, sourceChange, linkedEditTarget, sourceEditInfos);
        }
        else if (sourceChange.getSelection() != null) {
          Position selection = sourceChange.getSelection();
          String filePathOrUri = selection.getFile();
          DartFileInfo fileInfo = DartFileInfoKt.getDartFileInfo(project, filePathOrUri);
          VirtualFile file = fileInfo.findFile();
          if (file != null) {
            int offset = selection.getOffset();
            offset = DartAnalysisServerService.getInstance(project).getConvertedOffset(file, offset);
            navigateAsync(project, file, offset);
          }
        }
      }
    }, message, null);
  }

  public static List<SourceEditInfo> applySourceEdits(final @NotNull Project project,
                                                      final @NotNull VirtualFile file,
                                                      final @NotNull Document document,
                                                      final @NotNull List<? extends SourceEdit> edits,
                                                      final @NotNull Set<String> excludedIds) {
    final List<SourceEditInfo> result = new ArrayList<>(edits.size());
    final DartAnalysisServerService service = DartAnalysisServerService.getInstance(project);

    for (SourceEdit edit : edits) {
      if (excludedIds.contains(edit.getId())) {
        continue;
      }

      final int offset = service.getConvertedOffset(file, edit.getOffset());
      final int length = service.getConvertedOffset(file, edit.getOffset() + edit.getLength()) - offset;
      final String replacement = StringUtil.convertLineSeparators(edit.getReplacement());

      for (SourceEditInfo info : result) {
        if (info.resultingOriginalOffset > edit.getOffset()) {
          info.resultingOriginalOffset -= edit.getLength();
          info.resultingOriginalOffset += edit.getReplacement().length();
          info.resultingConvertedOffset -= length;
          info.resultingConvertedOffset += replacement.length();
        }
      }

      result.add(new SourceEditInfo(edit.getOffset(), offset, edit.getLength(), length,
                                    edit.getReplacement(), replacement));

      if (length != replacement.length() ||
          !replacement.equals(document.getText(TextRange.create(offset, offset + length)))) {
        document.replaceString(offset, offset + length, replacement);
      }
    }

    return result;
  }

  private static @NotNull Map<VirtualFile, SourceFileEdit> getContentFilesChanges(final @NotNull Project project,
                                                                                  final @NotNull SourceChange sourceChange,
                                                                                  final @NotNull Set<String> excludedIds)
    throws DartSourceEditException {

    final Map<VirtualFile, SourceFileEdit> map = new HashMap<>();
    final List<SourceFileEdit> fileEdits = sourceChange.getEdits();
    for (SourceFileEdit fileEdit : fileEdits) {
      boolean allEditsExcluded = true;
      for (SourceEdit edit : fileEdit.getEdits()) {
        if (!excludedIds.contains(edit.getId())) {
          allEditsExcluded = false;
          break;
        }
      }

      if (allEditsExcluded) {
        continue;
      }

      final VirtualFile file = findVirtualFile(project, fileEdit);
      if (file == null) {
        String filePathOrUri = fileEdit.getFile();
        throw new DartSourceEditException(DartBundle.message("error.failed.to.edit.file.file.not.found.0", filePathOrUri));
      }

      if (isInContent(project, file)) {
        map.put(file, fileEdit);
      }
    }
    if (map.isEmpty() && !fileEdits.isEmpty()) {
      String filePathOrUri = fileEdits.getFirst().getFile();
      throw new DartSourceEditException(DartBundle.message("error.none.of.the.files.were.in.this.project.content.0", filePathOrUri));
    }
    return map;
  }

  private static @Nullable ChangeTarget findChangeTarget(final @NotNull Project project, final @NotNull SourceChange sourceChange) {
    for (LinkedEditGroup group : sourceChange.getLinkedEditGroups()) {
      final List<Position> positions = group.getPositions();
      if (!positions.isEmpty()) {
        Position position = positions.getFirst();
        String filePathOrUri = position.getFile();
        DartFileInfo fileInfo = DartFileInfoKt.getDartFileInfo(project, filePathOrUri);
        VirtualFile virtualFile = fileInfo.findFile();
        if (virtualFile == null) {
          return null;
        }
        // find PsiFile
        final PsiFile psiFile = PsiManager.getInstance(project).findFile(virtualFile);
        if (psiFile == null) {
          return null;
        }

        return new ChangeTarget(project, virtualFile, psiFile, position.getOffset());
      }
    }
    return null;
  }

  private static int getLinkedEditConvertedOffset(final @NotNull Project project,
                                                  final @NotNull VirtualFile file,
                                                  final int linkedEditOffset,
                                                  final @NotNull List<? extends SourceEditInfo> editInfos) {
    // first check if linkedEditOffset is inside of some SourceEdit
    for (SourceEditInfo info : editInfos) {
      if (linkedEditOffset >= info.resultingOriginalOffset &&
          linkedEditOffset <= info.resultingOriginalOffset + info.originalReplacement.length()) {
        final String substring = info.originalReplacement.substring(0, linkedEditOffset - info.resultingOriginalOffset);
        final int crlfCount = StringUtil.getOccurrenceCount(substring, "\r\n");
        return info.resultingConvertedOffset + linkedEditOffset - info.resultingOriginalOffset - crlfCount;
      }
    }

    // if we are here, it means that linkedEditOffset is outside of all SourceEdits
    int leOffset = linkedEditOffset;

    // 1. find offset before any SourceEdits applied
    for (int i = editInfos.size() - 1; i >= 0; i--) {
      final SourceEditInfo info = editInfos.get(i);
      if (linkedEditOffset >= info.originalOffset) {
        leOffset -= info.originalReplacement.length();
        leOffset += info.originalLength;
      }
    }

    // 2. convert offset
    leOffset = DartAnalysisServerService.getInstance(project).getConvertedOffset(file, leOffset);

    // 3. find offset after all SourceEdits applied
    for (SourceEditInfo info : editInfos) {
      if (leOffset >= info.convertedOffset) {
        leOffset -= info.convertedLength;
        leOffset += info.normalizedReplacement.length();
      }
    }

    return leOffset;
  }

  public static @Nullable VirtualFile findVirtualFile(@NotNull Project project, @NotNull SourceFileEdit fileEdit) {
    String filePathOrUri = fileEdit.getFile();
    DartFileInfo fileInfo = DartFileInfoKt.getDartFileInfo(project, filePathOrUri);
    return fileInfo.findFile();
  }

  private static boolean isInContent(@NotNull Project project, @NotNull VirtualFile file) {
    return ProjectRootManager.getInstance(project).getFileIndex().isInContent(file);
  }

  public static @NotNull CompletableFuture<Editor> navigateAsync(final @NotNull Project project, final @NotNull VirtualFile file, final int offset) {
    // Consulo: no scroll type in OpenFileDescriptor, navigation scrolls to make the offset visible
    final OpenFileDescriptor descriptor = OpenFileDescriptorFactory.getInstance(project).newBuilder(file).offset(offset).build();
    return FileEditorManager.getInstance(project).openTextEditorAsync(descriptor, true);
  }

  private static void runLinkedEdits(final @NotNull Project project,
                                     final @NotNull SourceChange sourceChange,
                                     final @NotNull ChangeTarget target,
                                     final @NotNull List<? extends SourceEditInfo> sourceEditInfos) {
    final int caretOffset = getLinkedEditConvertedOffset(project, target.virtualFile, target.originalOffset, sourceEditInfos);
    navigateAsync(project, target.virtualFile, caretOffset).whenCompleteAsync((editor, error) -> {
      if (error != null || editor == null || editor.isDisposed() || project.isDisposed() || !target.psiFile.isValid()) {
        return;
      }
      CommandProcessor.getInstance().newCommand()
        .project(project)
        .name(LocalizeValue.ofNullable(sourceChange.getMessage()))
        .inWriteAction()
        .run(() -> runLinkedEdits(project, sourceChange, target, sourceEditInfos, editor));
    }, project.getUIAccess());
  }

  private static void runLinkedEdits(final @NotNull Project project,
                                     final @NotNull SourceChange sourceChange,
                                     final @NotNull ChangeTarget target,
                                     final @NotNull List<? extends SourceEditInfo> sourceEditInfos,
                                     final @NotNull Editor editor) {
    // Commit changes, otherwise TemplateBuilderImpl#buildTemplate() sees the old psiFile text.
    PsiDocumentManager.getInstance(project).commitDocument(editor.getDocument());
    final TemplateBuilder builder = TemplateBuilderFactory.getInstance().createTemplateBuilder(target.psiFile);
    boolean hasTextRanges = false;

    // fill the builder with ranges
    int groupIndex = 0;
    for (LinkedEditGroup group : sourceChange.getLinkedEditGroups()) {
      String mainVar = "group_" + groupIndex++;
      boolean firstPosition = true;
      groupIndex++;
      for (Position position : group.getPositions()) {
        String filePathOrUri = position.getFile();
        DartFileInfo fileInfo = DartFileInfoKt.getDartFileInfo(project, filePathOrUri);
        if (fileInfo instanceof DartLocalFileInfo localFileInfo && localFileInfo.getFilePath().equals(target.virtualFile.getPath())) {
          hasTextRanges = true;

          final int offset = getLinkedEditConvertedOffset(project, target.virtualFile, position.getOffset(), sourceEditInfos);
          final int end = offset + group.getLength();
          final TextRange range = new TextRange(offset, end);
          if (firstPosition) {
            firstPosition = false;
            final String text = editor.getDocument().getText(range);
            ConstantNode expression =
              new ConstantNode(text).withLookupItems(ContainerUtil.map(group.getSuggestions(), AssistUtils::createLookupElement));
            // Consulo: TemplateBuilderImpl.replaceRange(range, var, expression, alwaysStopAt) is internal, the file is the container element
            builder.replaceElement(target.psiFile, range, mainVar, expression, true);
          }
          else {
            final String positionVar = mainVar + "_" + offset;
            builder.replaceElement(target.psiFile, range, positionVar, mainVar, false);
          }
        }
      }
    }
    // run the template
    if (hasTextRanges) {
      builder.run(editor, true);
    }
  }

  private static class SourceEditInfo {
    private final int originalOffset;
    private int resultingOriginalOffset;
    private final int convertedOffset;
    private int resultingConvertedOffset;
    private final int originalLength;
    private final int convertedLength;
    private final String originalReplacement;
    private final String normalizedReplacement;

    SourceEditInfo(int originalOffset, int convertedOffset, int originalLength, int convertedLength,
                   String originalReplacement, String normalizedReplacement) {
      this.originalOffset = originalOffset;
      resultingOriginalOffset = originalOffset;
      this.convertedOffset = convertedOffset;
      resultingConvertedOffset = convertedOffset;
      this.originalLength = originalLength;
      this.convertedLength = convertedLength;
      this.originalReplacement = originalReplacement;
      this.normalizedReplacement = normalizedReplacement;
    }
  }

  private static LookupElement createLookupElement(LinkedEditSuggestion suggestion) {
    String value = suggestion.getValue();
    return LookupElementBuilder.create(value).withRenderer(new LookupElementRenderer<>() {
      @Override
      public void renderElement(final LookupElement element, final LookupElementPresentation presentation) {
        final Image icon = getIcon(suggestion.getKind());
        presentation.setIcon(icon);
        presentation.setItemText(value);
      }
    });
  }

  private static Image getIcon(String suggestionKind) {
    if (LinkedEditSuggestionKind.METHOD.equals(suggestionKind)) {
      return AllIcons.Nodes.Method;
    }
    if (LinkedEditSuggestionKind.PARAMETER.equals(suggestionKind)) {
      return AllIcons.Nodes.Parameter;
    }
    if (LinkedEditSuggestionKind.TYPE.equals(suggestionKind)) {
      return AllIcons.Nodes.Class;
    }
    if (LinkedEditSuggestionKind.VARIABLE.equals(suggestionKind)) {
      return AllIcons.Nodes.Variable;
    }
    return null;
  }
}

class ChangeTarget {
  final @NotNull Project project;
  final @NotNull VirtualFile virtualFile;
  final @NotNull PsiFile psiFile;
  final int originalOffset;

  ChangeTarget(final @NotNull Project project,
               final @NotNull VirtualFile virtualFile,
               final @NotNull PsiFile psiFile,
               final int originalOffset) {
    this.project = project;
    this.originalOffset = originalOffset;
    this.virtualFile = virtualFile;
    this.psiFile = psiFile;
  }
}
