Feature: scenarios mocking the same url at the same time

  Scenario Outline: a RestTemplate gets the mock of its own scenario (<name>)
    Given that calling "http://backend/greeting" will return "Hello <name>"
    Then calling "/rest-template-remote-hello" returns "Hello <name>"

    Examples:
      | name |
      | Darth |
      | Luke |
      | Leia |
      | Han |
      | Rey |
      | Finn |

  Scenario Outline: a RestClient configured with the url of the mocks gets the mock of its own scenario (<name>)
    Given that calling "/greeting" will return "Hello <name>"
    Then calling "/parallel/rest-client" returns "Hello <name>"

    Examples:
      | name |
      | Darth |
      | Luke |
      | Leia |
      | Han |
      | Rey |
      | Finn |

  Scenario Outline: the ExecutorService beans carry the lane (<name>)
    Given that calling "http://backend/greeting" will return "Hello <name>"
    Then calling "/parallel/executor-service" returns "Hello <name>"

    Examples:
      | name |
      | Darth |
      | Luke |
      | Leia |
      | Han |
      | Rey |
      | Finn |

  Scenario Outline: the lane follows the Reactor threads (<name>)
    Given that calling "http://backend/greeting" will return "Hello <name>"
    Then calling "/parallel/reactor" returns "Hello <name>"

    Examples:
      | name |
      | Darth |
      | Luke |
      | Leia |
      | Han |
      | Rey |
      | Finn |

  Scenario Outline: the scheduled methods are executed for each scenario (<name>)
    Given that calling "http://backend/greeting" will return "Hello <name>"
    Then within 5000ms calling "/parallel/scheduled" returns "Hello <name>"

    Examples:
      | name |
      | Darth |
      | Luke |
      | Leia |
      | Han |
      | Rey |
      | Finn |

  Scenario: the thread pool is not shut down while other scenarios are running
    Given the thread pool executor is cleaned between test runs
    When we start an infinite task
    Then during 500ms it is not true that infinite task has been shutdown

  Scenario: the server is the one expected by the execution of the pom.xml
    Then calling "/parallel/server" returns "{{{_properties.expectedServer}}}"
