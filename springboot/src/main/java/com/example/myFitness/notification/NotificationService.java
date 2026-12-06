package com.example.myFitness.notification;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import com.example.myFitness.profile.ProfileService;
import com.example.myFitness.profile.model.UserSearchResult;
import com.example.myFitness.trainerStudent.TrainerStudentService;
import com.example.myFitness.calendar.CalendarEvent;
import jakarta.annotation.PostConstruct;

@Service
public class NotificationService {
  private final Map<String, TrainerRequestNotification> notifications = new ConcurrentHashMap<>();
  private final ProfileService profileService;
  private final TrainerStudentService trainerStudentService;

  public NotificationService(ProfileService profileService, TrainerStudentService trainerStudentService) {
    this.profileService = profileService;
    this.trainerStudentService = trainerStudentService;
  }

  @PostConstruct
  void seedAcceptedTrainerRequestForTesting() {
    UserSearchResult trainer = profileService.getUserSearchResult("1");
    UserSearchResult student = profileService.getUserSearchResult("0");
    Instant respondedAt = Instant.now();
    TrainerRequestNotification acceptedRequest = new TrainerRequestNotification(
        "demo-gym-trainer-request-for-swim", trainer.id(), trainer.name(), student.id(),
        trainer.name() + " quiere ser tu entrenador", respondedAt, true, TrainerRequestStatus.ACCEPTED,
        NotificationType.TRAINER_REQUEST);
    notifications.putIfAbsent(acceptedRequest.id(), acceptedRequest);

    TrainerRequestNotification response = new TrainerRequestNotification(
        "demo-swim-accepted-gym-request", trainer.id(), trainer.name(), trainer.id(),
        student.name() + " ha aceptado la solicitud", respondedAt, false, TrainerRequestStatus.ACCEPTED,
        NotificationType.TRAINER_REQUEST_RESPONSE);
    notifications.putIfAbsent(response.id(), response);
  }

  public TrainerRequestNotification sendTrainerRequest(String trainerId, String recipientId) {
    if (!profileService.isTrainer(trainerId)) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Solo los entrenadores pueden enviar solicitudes");
    }
    if (trainerId.equals(recipientId)) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "No puedes enviarte una solicitud a ti mismo");
    }

    UserSearchResult trainer = profileService.getUserSearchResult(trainerId);
    UserSearchResult recipient = profileService.getUserSearchResult(recipientId);

    boolean alreadyPending = notifications.values().stream()
        .anyMatch(notification -> notification.trainerId().equals(trainerId)
            && notification.recipientId().equals(recipientId)
            && notification.status() == TrainerRequestStatus.PENDING);
    if (alreadyPending) {
      throw new ResponseStatusException(HttpStatus.CONFLICT, "Ya existe una solicitud pendiente");
    }

    TrainerRequestNotification notification = new TrainerRequestNotification(
        UUID.randomUUID().toString(), trainerId, trainer.name(), recipientId,
        trainer.name() + (recipient.isTrainer()
            ? " quiere que seas su entrenador"
            : " quiere ser tu entrenador"),
        Instant.now(), false, TrainerRequestStatus.PENDING,
        NotificationType.TRAINER_REQUEST);
    notifications.put(notification.id(), notification);
    return notification;
  }

  public List<TrainerRequestNotification> getNotifications(String recipientId) {
    return notifications.values().stream()
        .filter(notification -> notification.recipientId().equals(recipientId))
        .sorted(Comparator.comparing(TrainerRequestNotification::createdAt).reversed())
        .toList();
  }

  public void notifyWorkoutShared(String trainerId, String studentId, String workoutName) {
    UserSearchResult trainer = profileService.getUserSearchResult(trainerId);
    TrainerRequestNotification notification = new TrainerRequestNotification(
        UUID.randomUUID().toString(), trainerId, trainer.name(), studentId,
        trainer.name() + " te ha asignado la rutina " + workoutName,
        Instant.now(), false, null, NotificationType.WORKOUT_SHARED);
    notifications.put(notification.id(), notification);
  }

  public void notifyWorkoutUnshared(String trainerId, String studentId, String workoutName) {
    UserSearchResult trainer = profileService.getUserSearchResult(trainerId);
    TrainerRequestNotification notification = new TrainerRequestNotification(
        UUID.randomUUID().toString(), trainerId, trainer.name(), studentId,
        trainer.name() + " ha dejado de compartir la rutina " + workoutName + " contigo",
        Instant.now(), false, null, NotificationType.WORKOUT_UNSHARED);
    notifications.put(notification.id(), notification);
  }

  public void notifyGroupMemberAdded(
      String trainerId,
      String groupName,
      String addedStudentName,
      List<String> recipientIds) {
    UserSearchResult trainer = profileService.getUserSearchResult(trainerId);
    String message = "Se agregó a " + addedStudentName + " al grupo " + groupName + ".";
    recipientIds.forEach(recipientId -> addEventNotification(
        trainerId, trainer.name(), recipientId, message, NotificationType.GROUP_MEMBER_ADDED));
  }

  public void notifyGroupWorkoutShared(
      String trainerId,
      String groupName,
      String workoutName,
      List<String> recipientIds) {
    UserSearchResult trainer = profileService.getUserSearchResult(trainerId);
    String message = "Se compartió la rutina " + workoutName + " con el grupo " + groupName + ".";
    recipientIds.forEach(recipientId -> addEventNotification(
        trainerId, trainer.name(), recipientId, message, NotificationType.GROUP_WORKOUT_SHARED));
  }

  public void notifyGroupMessagePosted(
      String trainerId,
      String trainerName,
      String groupName,
      List<String> recipientIds) {
    String message = "El administrador " + trainerName + " publicó un mensaje en el grupo " + groupName + ".";
    recipientIds.forEach(recipientId -> addEventNotification(
        trainerId, trainerName, recipientId, message, NotificationType.GROUP_MESSAGE_POSTED));
  }

  public void notifyEventCreated(CalendarEvent event) {
    addEventNotification(
        event.trainerId(), event.trainerName(), event.studentId(),
        "El entrenador " + event.trainerName() + " creo un evento el dia " + eventDateTime(event)
            + (event.workoutTitle() == null ? "" : " con la rutina " + event.workoutTitle()),
        NotificationType.EVENT_CREATED);
  }

  public void notifyGroupEventCreated(CalendarEvent event) {
    String message = "Se ha creado un evento para el grupo " + event.groupName() + " el " + eventDateTime(event);
    event.recipientIds().forEach(recipientId -> addEventNotification(
        event.trainerId(), event.trainerName(), recipientId, message, NotificationType.EVENT_CREATED));
  }

  public void notifyEventCancelled(CalendarEvent event, String cancellingUserId) {
    boolean cancelledByTrainer = event.trainerId().equals(cancellingUserId);
    String cancellingName = cancelledByTrainer
        ? event.trainerName()
        : event.groupName() == null
            ? event.studentName()
            : profileService.getUserSearchResult(cancellingUserId).name();
    String message = event.groupName() == null
        ? cancellingName + " ha cancelado un evento del dia " + eventDateTime(event)
        : cancellingName + " ha cancelado un evento para el grupo " + event.groupName()
            + " del dia " + eventDateTime(event);
    if (cancelledByTrainer) {
      event.recipientIds().forEach(recipientId -> addEventNotification(
          event.trainerId(), event.trainerName(), recipientId, message, NotificationType.EVENT_CANCELLED));
    } else {
      addEventNotification(
          event.trainerId(), event.trainerName(), event.trainerId(), message, NotificationType.EVENT_CANCELLED);
    }
    addEventNotification(
        event.trainerId(), event.trainerName(), cancellingUserId,
        "Has cancelado un evento del dia " + eventDateTime(event),
        NotificationType.EVENT_CANCELLED);
  }

  private String eventDateTime(CalendarEvent event) {
    return event.date() + (event.time() == null || event.time().isBlank() ? "" : " a las " + event.time());
  }

  private void addEventNotification(
      String trainerId,
      String trainerName,
      String recipientId,
      String message,
      NotificationType type) {
    TrainerRequestNotification notification = new TrainerRequestNotification(
        UUID.randomUUID().toString(), trainerId, trainerName, recipientId,
        message, Instant.now(), false, null, type);
    notifications.put(notification.id(), notification);
  }

  public void notifyStudentRemovedFromTrainer(String trainerId, String studentId) {
    UserSearchResult trainer = profileService.getUserSearchResult(trainerId);
    addRelationshipRemovalNotification(
        trainerId, trainer.name(), studentId, "Ya no eres estudiante de " + trainer.name());
  }

  public void notifyTrainerRemovedByStudent(String trainerId, String studentId) {
    UserSearchResult trainer = profileService.getUserSearchResult(trainerId);
    UserSearchResult student = profileService.getUserSearchResult(studentId);
    addRelationshipRemovalNotification(
        trainerId, trainer.name(), trainerId, "Ya no eres entrenador de " + student.name());
  }

  private void addRelationshipRemovalNotification(
      String trainerId,
      String trainerName,
      String recipientId,
      String message) {
    TrainerRequestNotification notification = new TrainerRequestNotification(
        UUID.randomUUID().toString(), trainerId, trainerName, recipientId,
        message, Instant.now(), false, null, NotificationType.TRAINER_STUDENT_UNLINKED);
    notifications.put(notification.id(), notification);
  }

  public TrainerRequestNotification acceptTrainerRequest(String recipientId, String notificationId) {
    TrainerRequestNotification notification = requirePendingNotification(recipientId, notificationId);
    if (profileService.isTrainer(recipientId)) {
      trainerStudentService.linkStudent(recipientId, notification.trainerId());
    } else {
      trainerStudentService.linkStudent(notification.trainerId(), recipientId);
    }
    return updateStatus(notification, TrainerRequestStatus.ACCEPTED);
  }

  public TrainerRequestNotification declineTrainerRequest(String recipientId, String notificationId) {
    TrainerRequestNotification notification = requirePendingNotification(recipientId, notificationId);
    return updateStatus(notification, TrainerRequestStatus.DECLINED);
  }

  private TrainerRequestNotification requirePendingNotification(String recipientId, String notificationId) {
    TrainerRequestNotification notification = notifications.get(notificationId);
    if (notification == null || !notification.recipientId().equals(recipientId)) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Notificación no encontrada");
    }
    if (notification.status() != TrainerRequestStatus.PENDING) {
      throw new ResponseStatusException(HttpStatus.CONFLICT, "La solicitud ya fue respondida");
    }
    return notification;
  }

  private TrainerRequestNotification updateStatus(
      TrainerRequestNotification notification,
      TrainerRequestStatus status) {
    TrainerRequestNotification updated = new TrainerRequestNotification(
        notification.id(), notification.trainerId(), notification.trainerName(), notification.recipientId(),
        notification.message(), notification.createdAt(), true, status, notification.type());
    notifications.put(updated.id(), updated);

    UserSearchResult student = profileService.getUserSearchResult(notification.recipientId());
    String response = status == TrainerRequestStatus.ACCEPTED ? "ha aceptado" : "ha rechazado";
    TrainerRequestNotification responseNotification = new TrainerRequestNotification(
        UUID.randomUUID().toString(), notification.trainerId(), notification.trainerName(),
        notification.trainerId(), student.name() + " " + response + " la solicitud",
        Instant.now(), false, status, NotificationType.TRAINER_REQUEST_RESPONSE);
    notifications.put(responseNotification.id(), responseNotification);
    return updated;
  }
}