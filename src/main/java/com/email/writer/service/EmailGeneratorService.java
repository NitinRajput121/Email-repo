package com.email.writer.service;

import com.email.writer.dto.EmailRequest;
import com.email.writer.exception.AiRateLimitException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.util.retry.Retry;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

@Service
@RequiredArgsConstructor
public class EmailGeneratorService {

    private final WebClient webClient;

    @Value("${gemini.api.url}")
    private String geminiApiUrl;

    @Value("${gemini.api.key}")
    private String geminiApiKey;



        public String generateEmailReply(EmailRequest emailRequest) {
        //Build the prompt
        String prompt = buildPrompt(emailRequest);

            if (geminiApiKey == null || geminiApiKey.isBlank()) {
                return buildFallbackReply(emailRequest);
            }

        //craft a request
        Map<String, Object> requestBody = Map.of(
            "contents", new Object[]{
                Map.of("parts", new Object[]{
                    Map.of("text", prompt)
                        })
                }

        );
        try {
            //do request and get response
            String response = webClient.post()
                .uri(geminiApiUrl)
                .header("Content-Type", "application/json")
                .header("X-goog-api-key", geminiApiKey) // ✅ use this instead of query param
                .bodyValue(requestBody)
                .retrieve()
                .onStatus(status -> status.value() == 429,
                    clientResponse -> clientResponse.bodyToMono(String.class)
                        .defaultIfEmpty("")
                        .map(body -> new AiRateLimitException(
                            "Gemini API rate limit exceeded. Please wait and try again.",
                            body
                        )))
                .onStatus(HttpStatusCode::isError,
                    clientResponse -> clientResponse.bodyToMono(String.class)
                        .defaultIfEmpty("")
                        .map(body -> new RuntimeException(
                            "Gemini API request failed with status " + clientResponse.statusCode().value() +
                                (body.isBlank() ? "" : ": " + body)
                        )))
                .bodyToMono(String.class)
                .retryWhen(
                    Retry.backoff(2, Duration.ofSeconds(2))
                        .filter(AiRateLimitException.class::isInstance)
                )
                .block();

            //return response
            return extractResponse(response);
        } catch (AiRateLimitException e) {
            return buildFallbackReply(emailRequest);
        } catch (Exception e) {
            return buildFallbackReply(emailRequest);
        }

    }

    private String extractResponse(String respone) {
        try {
            //It is used to convert JSON ↔ Java objects.
            ObjectMapper mapper = new ObjectMapper();
            // Step 2: Parse JSON string to JsonNode
            JsonNode rootNode = mapper.readTree(respone);
            return rootNode.path("candidates")
                    .get(0)
                    .path("content")
                    .path("parts")
                    .get(0)
                    .path("text")
                    .asText();
        } catch (Exception e) {
            return  "Error processing request: " + e.getMessage();
        }
    }

    private String buildPrompt(EmailRequest emailRequest) {
        StringBuilder prompt = new StringBuilder();
        prompt.append("Generate a profession email reply for the following email content . Please do not generate the subject line");
        if (emailRequest.getTone() != null && !emailRequest.getTone().isEmpty()) {
            prompt.append("Use a ").append(emailRequest.getTone()).append(" tone. ");
        }
        prompt.append("\nOriginal email: \n").append(emailRequest.getEmailContent());
        return prompt.toString();
    }

    private String buildFallbackReply(EmailRequest emailRequest) {
        String tone = normalizeTone(emailRequest.getTone());
        String greeting = switch (tone) {
            case "friendly" -> "Hi,";
            case "formal" -> "Dear Sir/Madam,";
            default -> "Hello,";
        };

        String acknowledgement = switch (tone) {
            case "friendly" -> "Thanks for your email.";
            case "formal" -> "Thank you for your email and for sharing the details.";
            default -> "Thank you for your email.";
        };

        String body = inferReplyBody(emailRequest.getEmailContent(), tone);
        String closing = switch (tone) {
            case "friendly" -> "Best,";
            case "formal" -> "Kind regards,";
            default -> "Regards,";
        };

        List<String> fallbackReplies = List.of(
            String.join("\n\n",
                greeting,
                acknowledgement + " " + body,
                closing),
            String.join("\n\n",
                greeting,
                acknowledgement + " " + inferAvailabilityReply(emailRequest.getEmailContent(), tone),
                closing),
            String.join("\n\n",
                greeting,
                acknowledgement + " " + inferFollowUpReply(emailRequest.getEmailContent(), tone),
                closing),
            String.join("\n\n",
                greeting,
                acknowledgement + " " + inferConfirmationReply(emailRequest.getEmailContent(), tone),
                closing),
            String.join("\n\n",
                greeting,
                acknowledgement + " " + inferCoordinationReply(emailRequest.getEmailContent(), tone),
                closing),
            String.join("\n\n",
                greeting,
                acknowledgement + " " + inferAppreciationReply(emailRequest.getEmailContent(), tone),
                closing)
        );

        return fallbackReplies.get(ThreadLocalRandom.current().nextInt(fallbackReplies.size()));
    }

    private String normalizeTone(String tone) {
        if (tone == null || tone.isBlank()) {
            return "professional";
        }
        String normalizedTone = tone.trim().toLowerCase();
        return switch (normalizedTone) {
            case "formal", "friendly", "professional" -> normalizedTone;
            default -> "professional";
        };
    }

    private String inferReplyBody(String emailContent, String tone) {
        if (emailContent == null || emailContent.isBlank()) {
            return "I appreciate the update. Please let me know if there is anything specific you would like me to prepare or confirm.";
        }

        String normalizedContent = emailContent.toLowerCase();
        if (normalizedContent.contains("meet") || normalizedContent.contains("meeting") || normalizedContent.contains("tomorrow")) {
            return switch (tone) {
                case "friendly" -> "Tomorrow works for me. Please share a convenient time, and I will be happy to join.";
                case "formal" -> "I am available to meet tomorrow. Please let me know the preferred time, and I will make the necessary arrangements.";
                default -> "I am available to meet tomorrow. Please share a suitable time.";
            };
        }

        if (normalizedContent.contains("update") || normalizedContent.contains("status")) {
            return switch (tone) {
                case "friendly" -> "I appreciate the update and will review everything from my side.";
                case "formal" -> "I appreciate the update and will review the information carefully on my end.";
                default -> "I appreciate the update and will review the details on my end.";
            };
        }

        return switch (tone) {
            case "friendly" -> "I appreciate your message and will get back to you shortly with any next steps.";
            case "formal" -> "I appreciate your message and will respond with any necessary next steps at the earliest opportunity.";
            default -> "I appreciate your message and will follow up shortly with the next steps.";
        };
    }

    private String inferAvailabilityReply(String emailContent, String tone) {
        String normalizedContent = emailContent == null ? "" : emailContent.toLowerCase();
        if (normalizedContent.contains("meet") || normalizedContent.contains("meeting") || normalizedContent.contains("tomorrow")) {
            return switch (tone) {
                case "friendly" -> "I am happy to connect tomorrow. Just send over the time that works best for you.";
                case "formal" -> "I would be pleased to meet tomorrow. Kindly share the most convenient time for you.";
                default -> "I am available tomorrow. Please let me know a time that works for you.";
            };
        }
        return switch (tone) {
            case "friendly" -> "I am available and happy to help. Feel free to send the next details when ready.";
            case "formal" -> "I remain available to assist further. Please share any additional details at your convenience.";
            default -> "I am available to help further. Please share any additional details when convenient.";
        };
    }

    private String inferFollowUpReply(String emailContent, String tone) {
        String normalizedContent = emailContent == null ? "" : emailContent.toLowerCase();
        if (normalizedContent.contains("update") || normalizedContent.contains("status")) {
            return switch (tone) {
                case "friendly" -> "Thanks for the update. I will review it and follow up with you shortly.";
                case "formal" -> "Thank you for the update. I will review the information and revert with my response shortly.";
                default -> "Thank you for the update. I will review the details and follow up shortly.";
            };
        }
        return switch (tone) {
            case "friendly" -> "I have noted your message and will get back to you soon with the next steps.";
            case "formal" -> "I have noted your message and will respond shortly with the appropriate next steps.";
            default -> "I have noted your message and will follow up soon with the next steps.";
        };
    }

    private String inferConfirmationReply(String emailContent, String tone) {
        String normalizedContent = emailContent == null ? "" : emailContent.toLowerCase();
        if (normalizedContent.contains("confirm") || normalizedContent.contains("schedule") || normalizedContent.contains("meet")) {
            return switch (tone) {
                case "friendly" -> "That sounds good to me. Once you confirm the timing, I will be ready.";
                case "formal" -> "That arrangement works for me. Once the timing is confirmed, I will be prepared accordingly.";
                default -> "That works for me. Please confirm the timing and I will be ready.";
            };
        }
        return switch (tone) {
            case "friendly" -> "Everything sounds clear from my side. I am happy to proceed once you confirm.";
            case "formal" -> "Everything appears clear from my end. I would be glad to proceed upon your confirmation.";
            default -> "Everything looks clear from my side. I am happy to proceed once you confirm.";
        };
    }

    private String inferCoordinationReply(String emailContent, String tone) {
        String normalizedContent = emailContent == null ? "" : emailContent.toLowerCase();
        if (normalizedContent.contains("meet") || normalizedContent.contains("call") || normalizedContent.contains("discussion")) {
            return switch (tone) {
                case "friendly" -> "I would be glad to connect and discuss this further. Please share the best time for you.";
                case "formal" -> "I would be glad to discuss this further. Kindly share a suitable time for the meeting or call.";
                default -> "I would be glad to discuss this further. Please share a suitable time for the meeting or call.";
            };
        }
        return switch (tone) {
            case "friendly" -> "Let us stay in touch on this. I am happy to coordinate the next step with you.";
            case "formal" -> "Please feel free to keep me informed. I would be happy to coordinate the next steps.";
            default -> "Please keep me posted. I would be happy to coordinate the next steps.";
        };
    }

    private String inferAppreciationReply(String emailContent, String tone) {
        String normalizedContent = emailContent == null ? "" : emailContent.toLowerCase();
        if (normalizedContent.contains("thanks") || normalizedContent.contains("thank you") || normalizedContent.contains("update")) {
            return switch (tone) {
                case "friendly" -> "I appreciate you sharing this with me. I will take it forward from here and stay in touch.";
                case "formal" -> "I appreciate you sharing this information. I will review it carefully and remain in touch regarding the next steps.";
                default -> "I appreciate you sharing this information. I will review it and stay in touch regarding the next steps.";
            };
        }
        return switch (tone) {
            case "friendly" -> "Thank you again for reaching out. I appreciate it and will get back to you soon.";
            case "formal" -> "Thank you once again for reaching out. I appreciate it and will respond further as needed.";
            default -> "Thank you again for reaching out. I appreciate it and will follow up as needed.";
        };
    }
}
