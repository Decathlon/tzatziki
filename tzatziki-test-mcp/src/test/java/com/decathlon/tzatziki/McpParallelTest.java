package com.decathlon.tzatziki;

import org.junit.platform.suite.api.ConfigurationParameter;
import org.junit.platform.suite.api.IncludeEngines;
import org.junit.platform.suite.api.SelectDirectories;
import org.junit.platform.suite.api.Suite;

import static io.cucumber.junit.platform.engine.Constants.*;

/**
 * Executed in its own JVM with the system property tzatziki.parallel.lanes=4, see the pom.xml
 */
@Suite
@IncludeEngines("cucumber")
@SelectDirectories("src/test/resources/parallel")
@ConfigurationParameter(key = GLUE_PROPERTY_NAME, value = "com.decathlon.tzatziki.steps, com.decathlon.tzatziki.steps_weather")
@ConfigurationParameter(key = FILTER_TAGS_PROPERTY_NAME, value = "not @ignore")
@ConfigurationParameter(key = OBJECT_FACTORY_PROPERTY_NAME, value = "io.cucumber.spring.SpringFactory")
public class McpParallelTest {}
