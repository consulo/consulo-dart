// Copyright 2000-2024 JetBrains s.r.o. and contributors. Use of this source code is governed by the Apache 2.0 license.
package com.jetbrains.lang.dart.ide.formatter.settings;

import com.jetbrains.lang.dart.DartLanguage;
import consulo.annotation.component.ExtensionImpl;
import consulo.dart.localize.DartConsuloLocalize;
import consulo.language.Language;
import consulo.language.codeStyle.property.CodeStyleDescription;
import consulo.language.codeStyle.property.LanguageCodeStyleProvider;
import consulo.language.codeStyle.property.StandardCodeStyle;
import consulo.language.codeStyle.property.StandardCodeStylePages;
import consulo.localize.LocalizeValue;
import org.jetbrains.annotations.NotNull;

// Consulo: the code style is described by typed properties, there is no panel
@ExtensionImpl
public final class DartLanguageCodeStyleSettingsProvider implements LanguageCodeStyleProvider {

  @Override
  public @NotNull Language getLanguage() {
    return DartLanguage.INSTANCE;
  }

  @Override
  public void describe(@NotNull CodeStyleDescription description) {
    description.defaults()
      .set(StandardCodeStyle.RIGHT_MARGIN, 80)
      .set(StandardCodeStyle.INDENT_SIZE, 2)
      .set(StandardCodeStyle.CONTINUATION_INDENT_SIZE, 4)
      .set(StandardCodeStyle.TAB_SIZE, 2)
      .set(StandardCodeStyle.LINE_COMMENT_AT_FIRST_COLUMN, false)
      .set(StandardCodeStyle.LINE_COMMENT_ADD_SPACE, true);

    // 'dart format' decides about everything else, it only takes the line length
    description.page(StandardCodeStylePages.WRAPPING)
      .section(LocalizeValue.empty())
      .add(StandardCodeStyle.RIGHT_MARGIN, DartConsuloLocalize.codeStyleLineLength());
  }
}
