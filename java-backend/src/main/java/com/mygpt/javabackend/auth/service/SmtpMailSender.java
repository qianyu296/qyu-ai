package com.mygpt.javabackend.auth.service;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.List;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

import com.mygpt.javabackend.common.exception.BusinessException;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

@Component
public class SmtpMailSender {

    private static final Duration SOCKET_TIMEOUT = Duration.ofSeconds(15);

    public void send(SmtpConfig config, String to, String subject, String body) {
        validateConfig(config, to);
        try (SmtpSession session = connect(config)) {
            session.expect(220);
            session.command("EHLO " + localName(), 250);

            if (config.startTls() && !config.ssl()) {
                session.command("STARTTLS", 220);
                session.upgradeToTls(config.host());
                session.command("EHLO " + localName(), 250);
            }

            if (StringUtils.hasText(config.username())) {
                session.authenticate(config.username(), config.password());
            }

            session.command("MAIL FROM:<" + config.fromAddress() + ">", 250);
            session.command("RCPT TO:<" + to + ">", List.of(250, 251));
            session.command("DATA", 354);
            session.writeData(buildMessage(config, to, subject, body));
            session.expect(250);
            session.command("QUIT", 221);
        } catch (BusinessException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new BusinessException("邮箱验证码发送失败: " + rootMessage(exception));
        }
    }

    private SmtpSession connect(SmtpConfig config) throws IOException {
        Socket socket = config.ssl()
                ? SSLSocketFactory.getDefault().createSocket(config.host(), config.port())
                : new Socket(config.host(), config.port());
        socket.setSoTimeout((int) SOCKET_TIMEOUT.toMillis());
        if (socket instanceof SSLSocket sslSocket) {
            sslSocket.startHandshake();
        }
        return new SmtpSession(socket);
    }

    private String buildMessage(SmtpConfig config, String to, String subject, String body) {
        String from = formatMailbox(config.fromAddress(), config.fromName());
        StringBuilder message = new StringBuilder();
        message.append("From: ").append(from).append("\r\n");
        message.append("To: <").append(to).append(">\r\n");
        message.append("Subject: ").append(encodeHeader(subject)).append("\r\n");
        message.append("Date: ").append(DateTimeFormatter.RFC_1123_DATE_TIME.format(ZonedDateTime.now())).append("\r\n");
        message.append("MIME-Version: 1.0\r\n");
        message.append("Content-Type: text/plain; charset=UTF-8\r\n");
        message.append("Content-Transfer-Encoding: 8bit\r\n");
        message.append("\r\n");
        message.append(body).append("\r\n");
        return message.toString();
    }

    private String formatMailbox(String address, String name) {
        if (!StringUtils.hasText(name)) {
            return "<" + address + ">";
        }
        return encodeHeader(name.trim()) + " <" + address + ">";
    }

    private String encodeHeader(String value) {
        return "=?UTF-8?B?" + Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8)) + "?=";
    }

    private void validateConfig(SmtpConfig config, String to) {
        if (config == null || !StringUtils.hasText(config.host()) || config.port() <= 0) {
            throw new BusinessException("请先在管理员设置中配置 SMTP 主机和端口");
        }
        if (!StringUtils.hasText(config.fromAddress())) {
            throw new BusinessException("请先在管理员设置中配置发件邮箱");
        }
        if (!StringUtils.hasText(to)) {
            throw new BusinessException("收件邮箱不能为空");
        }
    }

    private String localName() {
        return "qyu-ai.local";
    }

    private String rootMessage(Throwable throwable) {
        Throwable current = throwable;
        while (current.getCause() != null) {
            current = current.getCause();
        }
        return current.getMessage() == null ? current.getClass().getSimpleName() : current.getMessage();
    }

    public record SmtpConfig(
            String host,
            int port,
            String username,
            String password,
            String fromAddress,
            String fromName,
            boolean ssl,
            boolean startTls
    ) {
    }

    private static class SmtpSession implements AutoCloseable {
        private Socket socket;
        private BufferedReader reader;
        private BufferedWriter writer;

        private SmtpSession(Socket socket) throws IOException {
            reset(socket);
        }

        private void upgradeToTls(String host) throws IOException {
            SSLSocketFactory socketFactory = (SSLSocketFactory) SSLSocketFactory.getDefault();
            Socket tlsSocket = socketFactory.createSocket(socket, host, socket.getPort(), true);
            if (tlsSocket instanceof SSLSocket sslSocket) {
                sslSocket.startHandshake();
            }
            reset(tlsSocket);
        }

        private void reset(Socket nextSocket) throws IOException {
            socket = nextSocket;
            reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            writer = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
        }

        private void authenticate(String username, String password) throws IOException {
            String plain = "\0" + username + "\0" + (password == null ? "" : password);
            Response response = rawCommand("AUTH PLAIN " + Base64.getEncoder().encodeToString(plain.getBytes(StandardCharsets.UTF_8)));
            if (response.code() == 235) {
                return;
            }
            command("AUTH LOGIN", 334);
            command(Base64.getEncoder().encodeToString(username.getBytes(StandardCharsets.UTF_8)), 334);
            command(Base64.getEncoder().encodeToString((password == null ? "" : password).getBytes(StandardCharsets.UTF_8)), 235);
        }

        private void command(String command, int expectedCode) throws IOException {
            command(command, List.of(expectedCode));
        }

        private void command(String command, List<Integer> expectedCodes) throws IOException {
            Response response = rawCommand(command);
            if (!expectedCodes.contains(response.code())) {
                throw new BusinessException("SMTP 响应异常: " + response.text());
            }
        }

        private Response rawCommand(String command) throws IOException {
            writer.write(command);
            writer.write("\r\n");
            writer.flush();
            return readResponse();
        }

        private void writeData(String data) throws IOException {
            for (String line : data.replace("\r\n", "\n").split("\n", -1)) {
                if (line.startsWith(".")) {
                    writer.write(".");
                }
                writer.write(line);
                writer.write("\r\n");
            }
            writer.write(".\r\n");
            writer.flush();
        }

        private void expect(int expectedCode) throws IOException {
            Response response = readResponse();
            if (response.code() != expectedCode) {
                throw new BusinessException("SMTP 响应异常: " + response.text());
            }
        }

        private Response readResponse() throws IOException {
            StringBuilder text = new StringBuilder();
            int code = -1;
            String line;
            do {
                line = reader.readLine();
                if (line == null) {
                    throw new BusinessException("SMTP 连接已关闭");
                }
                text.append(line).append('\n');
                if (line.length() >= 3) {
                    try {
                        code = Integer.parseInt(line.substring(0, 3));
                    } catch (NumberFormatException ignored) {
                        code = -1;
                    }
                }
            } while (line.length() >= 4 && line.charAt(3) == '-');
            return new Response(code, text.toString().trim());
        }

        @Override
        public void close() throws IOException {
            socket.close();
        }
    }

    private record Response(int code, String text) {
    }
}
