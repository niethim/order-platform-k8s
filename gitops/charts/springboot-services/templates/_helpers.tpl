{{/*
Resource name = release name (so the Service DNS name is exactly the service name).
*/}}
{{- define "springboot-services.fullname" -}}
{{- default .Release.Name .Values.fullnameOverride | trunc 63 | trimSuffix "-" }}
{{- end }}

{{/*
Selector labels are immutable on a Deployment: only the stable ones belong here.
app.kubernetes.io/name is the service name; Fluent Bit turns it into the Loki `app` label.
*/}}
{{- define "springboot-services.selectorLabels" -}}
app.kubernetes.io/name: {{ include "springboot-services.fullname" . }}
app.kubernetes.io/instance: {{ .Release.Name }}
{{- end }}

{{- define "springboot-services.labels" -}}
helm.sh/chart: {{ printf "%s-%s" .Chart.Name .Chart.Version | replace "+" "_" | trunc 63 | trimSuffix "-" }}
{{ include "springboot-services.selectorLabels" . }}
app.kubernetes.io/part-of: order-platform
app.kubernetes.io/version: {{ .Values.appVersion | toString | trunc 63 | quote }}
app.kubernetes.io/managed-by: {{ .Release.Service }}
{{- end }}

{{/*
repository@digest when a digest is set, repository:tag otherwise; fails if neither.
*/}}
{{- define "springboot-services.image" -}}
{{- $repo := required "image.repository is required" .Values.image.repository -}}
{{- if .Values.image.digest -}}
{{- if not (hasPrefix "sha256:" .Values.image.digest) -}}
{{- fail "image.digest must look like sha256:<hex>" -}}
{{- end -}}
{{- printf "%s@%s" $repo .Values.image.digest -}}
{{- else if .Values.image.tag -}}
{{- $tag := .Values.image.tag | toString -}}
{{- if eq $tag "latest" -}}
{{- fail "image.tag must not be latest" -}}
{{- end -}}
{{- printf "%s:%s" $repo $tag -}}
{{- else -}}
{{- fail "set image.digest (preferred) or image.tag" -}}
{{- end -}}
{{- end }}
