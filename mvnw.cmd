@REM Maven Wrapper script for Windows
@REM ----------------------------------------------------------------------------
@REM Licensed to the Apache Software Foundation (ASF) under one
@REM or more contributor license agreements.

@if "%__MVNW_ARG0__%"=="" (%__MVNW_ARG0__%=%0)

@setlocal enableExtensions

@set MVNW_DIR=%~dp0
@set MAVEN_PROJECTBASEDIR=%MVNW_DIR%..

@set JAVA_HOME=%JAVA_HOME%
@if "%JAVA_HOME%"=="" set JAVA_HOME=C:\Program Files\Java\jdk-23

@set CLASSPATH=%MAVEN_PROJECTBASEDIR%\.mvn\wrapper\maven-wrapper.jar

@"%JAVA_HOME%\bin\java.exe" ^
  -classpath "%CLASSPATH%" ^
  org.apache.maven.wrapper.MavenWrapperMain %*
