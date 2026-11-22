param(
    [int]$Port = 8787,
    [string]$Reply = "SELECT TOP 10 CustomerId, FirstName, LastName FROM Customer ORDER BY CustomerId;"
)

# Локальная заглушка OpenAI-совместимого API — только для проверки плагина.
# Слушает http://127.0.0.1:<Port>/v1/chat/completions, ничего не пишет на диск.
$ErrorActionPreference = 'Stop'
$prefix = "http://127.0.0.1:$Port/v1/chat/completions/"

$listener = New-Object System.Net.HttpListener
$listener.Prefixes.Add($prefix)
$listener.Start()
Write-Host "MOCK LLM слушает $prefix"
Write-Host "Ответ: $Reply"
Write-Host 'Остановить: Ctrl+C'
Write-Host ''

try {
    while ($listener.IsListening) {
        $context = $listener.GetContext()
        $request = $context.Request
        $reader = New-Object System.IO.StreamReader($request.InputStream,
            [System.Text.Encoding]::UTF8)
        $body = $reader.ReadToEnd()
        $reader.Close()

        $auth = $request.Headers['Authorization']
        $model = 'mock-model'
        if ($body -match '"model"\s*:\s*"([^"]+)"') { $model = $matches[1] }

        Write-Host ("[{0}] POST {1}  bytes={2}  auth={3}  model={4}" -f `
            (Get-Date -Format 'HH:mm:ss'), $request.Url.AbsolutePath, $body.Length,
            ($(if ($auth) { 'есть' } else { 'нет' })), $model)
        Write-Host ("  начало payload: {0}" -f $body.Substring(0, [Math]::Min(160, $body.Length)))

        $escaped = $Reply.Replace('\', '\\').Replace('"', '\"')
        $json = '{"id":"mock-1","object":"chat.completion","model":"' + $model +
                '","choices":[{"index":0,"message":{"role":"assistant","content":"' +
                $escaped + '"},"finish_reason":"stop"}],' +
                '"usage":{"prompt_tokens":10,"completion_tokens":10,"total_tokens":20}}'
        $bytes = [System.Text.Encoding]::UTF8.GetBytes($json)

        $context.Response.StatusCode = 200
        $context.Response.ContentType = 'application/json; charset=utf-8'
        $context.Response.ContentLength64 = $bytes.Length
        $context.Response.OutputStream.Write($bytes, 0, $bytes.Length)
        $context.Response.OutputStream.Close()
    }
} finally {
    $listener.Stop()
    $listener.Close()
    Write-Host 'MOCK LLM остановлен'
}
