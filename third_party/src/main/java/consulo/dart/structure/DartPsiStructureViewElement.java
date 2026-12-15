package consulo.dart.structure;

import consulo.annotation.access.RequiredReadAction;
import consulo.util.concurrent.coroutine.Coroutine;
import consulo.navigation.NavigationResult;
import consulo.navigation.NavigationRequest;
import consulo.navigation.NavigateOptions;
import consulo.navigation.Navigatable;
import com.jetbrains.lang.dart.psi.*;
import com.jetbrains.lang.dart.psi.impl.DartPsiCompositeElementImpl;
import com.jetbrains.lang.dart.resolve.ComponentNameScopeProcessor;
import com.jetbrains.lang.dart.util.DartClassResolveResult;
import com.jetbrains.lang.dart.util.DartResolveUtil;
import consulo.fileEditor.structureView.StructureViewTreeElement;
import consulo.fileEditor.structureView.tree.SortableTreeElement;
import consulo.fileEditor.structureView.tree.TreeElement;
import consulo.language.psi.PsiElement;
import consulo.language.psi.resolve.ResolveState;
import consulo.navigation.ItemPresentation;
import consulo.navigation.NavigationItem;

import jakarta.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * @author: Fedor.Korotkov
 */
public class DartPsiStructureViewElement implements StructureViewTreeElement, SortableTreeElement {
  private final PsiElement myElement;

  public DartPsiStructureViewElement(final PsiElement element) {
    myElement = element;
  }

  @Override
  public Object getValue() {
    return myElement;
  }

  @Override
  public Coroutine<NavigationRequest, NavigationResult> navigateAsync() {
    return myElement instanceof NavigationItem navItem ? navItem.navigateAsync() : Navigatable.noNavigation();
  }

  @Override
  @RequiredReadAction
  public NavigateOptions calcNavigateOptions() {
    return myElement instanceof NavigationItem navItem ? navItem.calcNavigateOptions() : NavigateOptions.NONE;
  }

  @Nullable
  @Override
  public ItemPresentation getPresentation() {
    return myElement instanceof NavigationItem ? ((NavigationItem)myElement).getPresentation() : null;
  }

  @Override
  public TreeElement[] getChildren() {
    final List<TreeElement> result = new ArrayList<TreeElement>();
    if (myElement instanceof DartFile) {
      Set<DartComponentName> componentNames = new HashSet<DartComponentName>();
      DartPsiCompositeElementImpl
        .processDeclarationsImpl(myElement, new ComponentNameScopeProcessor(componentNames), ResolveState.initial(), null);
      for (DartComponentName componentName : componentNames) {
        PsiElement parent = componentName.getParent();
        if (parent instanceof DartComponent) {
          result.add(new DartPsiStructureViewElement(parent));
        }
      }
    }
    else if (myElement instanceof DartClass) {
      final DartClass dartClass = (DartClass)myElement;
      final DartClassResolveResult superClass = DartResolveUtil.resolveClassByType(dartClass.getSuperClass());
      if (superClass.getDartClass() != null) {
        result.add(new DartPsiStructureViewElement(superClass.getDartClass()));
      }
      for (DartType type : DartResolveUtil.getImplementsAndMixinsList(dartClass)) {
        DartClassResolveResult superInterface = DartResolveUtil.resolveClassByType(type);
        if (superInterface.getDartClass() == null) {
          continue;
        }
        result.add(new DartPsiStructureViewElement(superInterface.getDartClass()));
      }
      List<DartComponent> subNamedComponents = new ArrayList<>(DartResolveUtil.getNamedSubComponents(dartClass));
      subNamedComponents.sort(Comparator.comparingInt(DartComponent::getTextOffset));
      for (DartComponent subNamedComponent : subNamedComponents) {
        result.add(new DartPsiStructureViewElement(subNamedComponent));
      }
    }
    return result.toArray(new TreeElement[result.size()]);
  }

  @Override
  public String getAlphaSortKey() {
    final String result = myElement instanceof NavigationItem ? ((NavigationItem)myElement).getName() : null;
    return result == null ? "" : result;
  }

  public PsiElement getRealElement() {
    return myElement;
  }
}
