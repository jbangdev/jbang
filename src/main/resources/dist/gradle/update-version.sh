#!/bin/bash

export GRADLE_VERSION=8.14.8

touch build.gradle
touch settings.gradle

./gradlew --no-daemon wrapper --gradle-version $GRADLE_VERSION

rm -f -r .gradle build.gradle settings.gradle

tree -a

git status
git diff
