package com.jetbrains.lang.dart.ide;

import com.jetbrains.lang.dart.psi.DartComponent;
import consulo.annotation.component.ExtensionImpl;
import consulo.content.scope.SearchScope;
import consulo.ide.navigation.GotoSymbolContributor;
import consulo.language.psi.PsiElement;
import consulo.language.psi.SyntaxTraverser;
import consulo.language.psi.search.FindSymbolParameters;
import consulo.language.psi.stub.FileBasedIndex;
import consulo.language.psi.stub.IdFilter;
import consulo.navigation.NavigationItem;
import consulo.util.collection.JBIterable;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.function.Predicate;

import static com.jetbrains.lang.dart.ide.index.DartSymbolIndex.DART_SYMBOL_INDEX;

@ExtensionImpl
public final class DartSymbolContributor implements GotoSymbolContributor {
    @Override
    public void processNames(@NotNull Predicate<String> processor, @NotNull SearchScope scope, @Nullable IdFilter filter) {
        FileBasedIndex.getInstance().processAllKeys(DART_SYMBOL_INDEX, processor, scope, null);
    }

    @Override
    public void processElementsWithName(
        @NotNull String name,
        @NotNull Predicate<NavigationItem> processor,
        @NotNull FindSymbolParameters parameters
    ) {
        DartClassContributor.doProcessElements(DART_SYMBOL_INDEX, DartSymbolContributor::getComponents, name, processor, parameters);
    }

    private static JBIterable<DartComponent> getComponents(PsiElement context) {
        return SyntaxTraverser.psiTraverser(context).traverse().filter(DartComponent.class);
    }
}
