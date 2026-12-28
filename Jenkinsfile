// Declarative Jenkins pipeline for aegispay-risk-soa-svc.
// Free self-hosted Jenkins (MIT) + optional SonarQube Community Build (LGPLv3).
// Runs PR / merge-candidate tests (unit + ArchUnit + OIDC + gRPC). Native image builds are disabled.

pipeline {
  agent any

  options {
    timestamps()
    disableConcurrentBuilds()
    buildDiscarder(logRotator(numToKeepStr: '20'))
    timeout(time: 20, unit: 'MINUTES')
  }

  parameters {
    booleanParam(name: 'RUN_SONAR', defaultValue: true, description: 'Run SonarQube scan when SONAR_HOST_URL is configured')
  }

  environment {
    MAVEN_OPTS = '-Xmx1536m'
    QUARKUS_NATIVE_ENABLED = 'false'
    SONAR_PROJECT_KEY = 'aegispay-risk-soa-svc'
  }

  stages {
    stage('Checkout') {
      steps {
        checkout scm
      }
    }

    stage('YAML Syntax Check') {
      steps {
        sh '''
python3 - <<'PY'
import os, sys, yaml
skip_dirs = {".git", "node_modules", "target", "templates"}
errors = []
checked = 0
for root, dirs, files in os.walk("."):
    dirs[:] = [d for d in dirs if d not in skip_dirs]
    for fname in sorted(files):
        if fname.endswith((".yml", ".yaml")):
            path = os.path.join(root, fname)
            checked += 1
            try:
                with open(path, "r", encoding="utf-8") as fh:
                    list(yaml.safe_load_all(fh))
            except yaml.YAMLError as exc:
                errors.append(f"{path}: {exc}")
print(f"Checked {checked} YAML file(s).")
if errors:
    print("\\n".join(errors))
    sys.exit(1)
PY
'''
      }
    }

    stage('Build & Merge Tests (JVM Only)') {
      steps {
        sh 'mvn -B -ntp -Dquarkus.native.enabled=false clean verify'
      }
    }

    stage('SonarQube Analysis') {
      when {
        allOf {
          expression { params.RUN_SONAR }
          expression { env.SONAR_HOST_URL?.trim() }
        }
      }
      steps {
        withCredentials([string(credentialsId: 'sonar-token', variable: 'SONAR_TOKEN')]) {
          sh '''
            mvn -B -ntp org.sonarsource.scanner.maven:sonar-maven-plugin:sonar \
              -Dsonar.projectKey="${SONAR_PROJECT_KEY}" \
              -Dsonar.host.url="${SONAR_HOST_URL}" \
              -Dsonar.token="${SONAR_TOKEN}" \
              -Dsonar.coverage.jacoco.xmlReportPaths=target/site/jacoco/jacoco.xml
          '''
        }
      }
    }
  }

  post {
    always {
      junit allowEmptyResults: true, testResults: 'target/surefire-reports/*.xml,target/failsafe-reports/*.xml'
    }
    failure {
      echo 'Merge verification failed — do not merge until tests and checks pass.'
    }
  }
}
