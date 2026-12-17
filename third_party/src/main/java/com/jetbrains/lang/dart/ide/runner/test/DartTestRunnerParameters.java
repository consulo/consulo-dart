// Copyright 2000-2024 JetBrains s.r.o. and contributors. Use of this source code is governed by the Apache 2.0 license.
package com.jetbrains.lang.dart.ide.runner.test;

import com.jetbrains.lang.dart.ide.runner.server.DartCommandLineRunnerParameters;
import consulo.dart.localize.DartLocalize;
import consulo.execution.configuration.RuntimeConfigurationError;
import consulo.localize.LocalizeValue;
import consulo.project.Project;
import consulo.util.lang.StringUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public class DartTestRunnerParameters extends DartCommandLineRunnerParameters implements Cloneable {
    private @NotNull Scope myScope = Scope.FILE;
    private @Nullable String myTestName = null;
    private @Nullable String myTargetName = null;
    private @Nullable String myTestRunnerOptions = null;

    public @NotNull Scope getScope() {
        return myScope;
    }

    public void setScope(final Scope scope) {
        if (scope != null) { // null in case of corrupted storage
            if (scope == Scope.GROUP || scope == Scope.METHOD) {
                myScope = Scope.GROUP_OR_TEST_BY_NAME;
            }
            else {
                myScope = scope;
            }
        }
    }

    /**
     * @return Test group name or individual test name
     */
    public @Nullable String getTestName() {
        return myTestName;
    }

    public void setTestName(final @Nullable String name) {
        myTestName = name;
    }

    public @Nullable String getTargetName() {
        return myTargetName;
    }

    public void setTargetName(final @Nullable String name) {
        myTargetName = name;
    }

    public @Nullable String getTestRunnerOptions() {
        return myTestRunnerOptions;
    }

    public void setTestRunnerOptions(@Nullable String testRunnerOptions) {
        myTestRunnerOptions = testRunnerOptions;
    }

    @Override
    public void check(@NotNull Project project) throws RuntimeConfigurationError {
        super.check(project);

        if (myScope == Scope.GROUP_OR_TEST_BY_NAME && StringUtil.isEmpty(myTestName)) {
            throw new RuntimeConfigurationError(DartLocalize.dialogMessageGroupOrTestNameNotSpecified());
        }
    }

    @Override
    protected final DartTestRunnerParameters clone() throws CloneNotSupportedException {
        return (DartTestRunnerParameters) super.clone();
    }

    public enum Scope {
        FOLDER(DartLocalize.testModeAllInFolder()),
        FILE(DartLocalize.testModeAllInFile()),
        /**
         * @deprecated GROUP_OR_TEST_BY_NAME used instead
         */
        @Deprecated(forRemoval = true)
        GROUP(LocalizeValue.localizeTODO("Test group")),
        /**
         * @deprecated GROUP_OR_TEST_BY_NAME used instead
         */
        @Deprecated(forRemoval = true)
        METHOD(LocalizeValue.localizeTODO("Test name")),
        GROUP_OR_TEST_BY_NAME(DartLocalize.testModeTestGroupOrTestByName()),
        MULTIPLE_NAMES(LocalizeValue.empty()); // Used by test re-runner action; not visible in UI

        private final LocalizeValue myPresentableName;

        Scope(LocalizeValue presentableName) {
            myPresentableName = presentableName;
        }

        public LocalizeValue getPresentableName() {
            return myPresentableName;
        }
    }
}
