package io.github.taylan1477.massvideocutter.ui;

import io.github.taylan1477.massvideocutter.core.trimdb.DesktopOAuthHelper;
import io.github.taylan1477.massvideocutter.core.trimdb.RankProgressHelper;
import io.github.taylan1477.massvideocutter.core.trimdb.TrimDbApiClient;
import io.github.taylan1477.massvideocutter.core.trimdb.TrimDbApiClient.LeaderboardEntry;
import io.github.taylan1477.massvideocutter.core.trimdb.TrimDbApiClient.PublicProfile;
import io.github.taylan1477.massvideocutter.core.trimdb.TrimDbApiClient.RecipeSummary;
import io.github.taylan1477.massvideocutter.model.TrimRecipe;
import io.github.taylan1477.massvideocutter.util.AppSettings;
import javafx.application.Platform;
import javafx.collections.ListChangeListener;
import javafx.fxml.FXML;
import javafx.fxml.FXMLLoader;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.ProgressIndicator;
import javafx.scene.control.SelectionMode;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Circle;
import javafx.stage.Modality;
import javafx.stage.Stage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * Controller for the unified TrimDB Community Hub dialog
 * (My Profile + Account Sign-In + Community Leaderboard + Public Profile Preview).
 */
public class ProfileHubController {

    private static final Logger logger = LoggerFactory.getLogger(ProfileHubController.class);
    private static final String STYLE_CSS = "/io/github/taylan1477/massvideocutter/css/style.css";

    @FXML private ProgressIndicator loadingIndicator;
    @FXML private Button btnRefresh;
    @FXML private TabPane hubTabPane;
    @FXML private Tab profileTab;
    @FXML private Tab leaderboardTab;

    // My Profile Tab — Signed Out
    @FXML private VBox signedOutBox;
    @FXML private Button googleLoginButton;
    @FXML private VBox devLoginBox;
    @FXML private TextField emailField;
    @FXML private TextField displayNameField;
    @FXML private Button devLoginButton;

    // My Profile Tab — Signed In
    @FXML private VBox signedInProfileBox;
    @FXML private Label myAvatarInitials;
    @FXML private ImageView myAvatarImage;
    @FXML private Label myDisplayNameLabel;
    @FXML private Label myRankBadge;
    @FXML private Label myCustomTitleBadge;
    @FXML private Label myBioLabel;
    @FXML private ProgressBar myXpBar;
    @FXML private Label myXpLabel;
    @FXML private Button btnEditProfile;
    @FXML private Button btnSignOut;
    @FXML private Label statRecipesValue;
    @FXML private Label statDownloadsValue;
    @FXML private Label statVideosValue;
    @FXML private Label statTimeSavedValue;
    @FXML private Button btnMergeSelected;
    @FXML private ListView<RecipeSummary> myRecipesListView;

    // Leaderboard Tab
    @FXML private VBox leaderboardListPane;
    @FXML private ToggleButton btnTopCreators;
    @FXML private ToggleButton btnTopTrimmers;
    @FXML private ToggleGroup leaderboardModeGroup;
    @FXML private ListView<LeaderboardEntry> leaderboardListView;

    // Leaderboard Drill-Down — Public Profile
    @FXML private VBox publicProfilePane;
    @FXML private Button btnBackToLeaderboard;
    @FXML private Label pubAvatarInitials;
    @FXML private ImageView pubAvatarImage;
    @FXML private Label pubDisplayNameLabel;
    @FXML private Label pubRankBadge;
    @FXML private Label pubCustomTitleBadge;
    @FXML private Label pubBioLabel;
    @FXML private ProgressBar pubXpBar;
    @FXML private Label pubXpLabel;
    @FXML private Label pubStatRecipesValue;
    @FXML private Label pubStatDownloadsValue;
    @FXML private Label pubStatVideosValue;
    @FXML private Label pubStatTimeSavedValue;
    @FXML private ListView<RecipeSummary> pubRecipesListView;

    @FXML private Label statusLabel;
    @FXML private Button btnClose;

    private final AppSettings settings = AppSettings.getInstance();
    private final DesktopOAuthHelper oauthHelper = new DesktopOAuthHelper();

    private PublicProfile currentOwnProfile;
    private TrimRecipe selectedRecipeToApply;
    private boolean authOrProfileChanged = false;
    private String latestRank = "";

    @FXML
    public void initialize() {
        configureRecipeListView(myRecipesListView, true);
        myRecipesListView.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        myRecipesListView.getSelectionModel().getSelectedItems().addListener(
                (ListChangeListener<RecipeSummary>) change -> updateMergeButtonState());
        configureRecipeListView(pubRecipesListView, false);
        configureLeaderboardListView();

        refreshAuthVisibility();
        loadServerAuthConfigAsync();
        if (settings.isLoggedIn()) {
            loadOwnProfileAsync();
        }
        loadLeaderboardAsync();
    }

    public void selectInitialTab(int tabIndex) {
        if (hubTabPane == null || hubTabPane.getTabs().isEmpty()) {
            return;
        }
        int clamped = Math.max(0, Math.min(tabIndex, hubTabPane.getTabs().size() - 1));
        hubTabPane.getSelectionModel().select(clamped);
    }

    public TrimRecipe getSelectedRecipeToApply() {
        return selectedRecipeToApply;
    }

    public boolean isAuthOrProfileChanged() {
        return authOrProfileChanged;
    }

    public String getLatestRank() {
        return latestRank;
    }

    @FXML
    private void handleRefresh() {
        loadServerAuthConfigAsync();
        if (settings.isLoggedIn()) {
            loadOwnProfileAsync();
        }
        if (publicProfilePane.isVisible() && publicProfilePane.getUserData() instanceof Long userId) {
            loadPublicProfileAsync(userId);
        } else {
            loadLeaderboardAsync();
        }
    }

    @FXML
    private void handleGoogleLogin() {
        setBusy(true, "Waiting for Google sign-in in your browser...");
        Thread worker = new Thread(() -> {
            try {
                DesktopOAuthHelper.CallbackResult res = oauthHelper.authenticateWithBrowser(
                        settings.getTrimDbBaseUrl(), 120);
                settings.setAuthToken(res.token());
                settings.setUserDisplayName(res.displayName());
                settings.setUserEmail(res.email());
                settings.save();
                Platform.runLater(() -> {
                    authOrProfileChanged = true;
                    setBusy(false, "Signed in with Google!");
                    refreshAuthVisibility();
                    loadOwnProfileAsync();
                });
            } catch (Exception ex) {
                logger.error("Google OAuth sign-in failed", ex);
                Platform.runLater(() -> setBusy(false, "Google sign-in failed: " + ex.getMessage()));
            }
        }, "trimdb-hub-google-oauth");
        worker.setDaemon(true);
        worker.start();
    }

    @FXML
    private void handleDevLogin() {
        String email = emailField.getText() != null ? emailField.getText().trim() : "";
        String displayName = displayNameField.getText() != null ? displayNameField.getText().trim() : "";
        if (email.isEmpty() || displayName.isEmpty()) {
            statusLabel.setText("Please enter both email and display name.");
            return;
        }

        setBusy(true, "Signing in...");
        Thread worker = new Thread(() -> {
            try {
                TrimDbApiClient client = new TrimDbApiClient();
                TrimDbApiClient.AuthSession session = client.devLogin(email, displayName);
                settings.setAuthToken(session.token());
                settings.setUserDisplayName(session.user() != null ? session.user().displayName() : displayName);
                settings.setUserEmail(session.user() != null ? session.user().email() : email);
                settings.save();
                Platform.runLater(() -> {
                    authOrProfileChanged = true;
                    setBusy(false, "Signed in successfully!");
                    refreshAuthVisibility();
                    loadOwnProfileAsync();
                });
            } catch (Exception ex) {
                logger.error("Dev login failed", ex);
                Platform.runLater(() -> setBusy(false, "Sign in failed: " + ex.getMessage()));
            }
        }, "trimdb-hub-dev-login");
        worker.setDaemon(true);
        worker.start();
    }

    @FXML
    private void handleEditProfile() {
        if (currentOwnProfile == null) {
            statusLabel.setText("Load your profile first before editing.");
            return;
        }
        try {
            FXMLLoader loader = new FXMLLoader(Objects.requireNonNull(
                    getClass().getResource("/io/github/taylan1477/massvideocutter/edit_profile_dialog.fxml")));
            Parent root = loader.load();

            EditProfileController controller = loader.getController();
            controller.initProfile(currentOwnProfile);

            Stage stage = new Stage();
            stage.setTitle("Edit Profile");
            stage.initModality(Modality.APPLICATION_MODAL);
            stage.initOwner(btnEditProfile.getScene().getWindow());
            Scene scene = new Scene(root);
            scene.getStylesheets().add(Objects.requireNonNull(getClass().getResource(STYLE_CSS)).toExternalForm());
            stage.setScene(scene);
            stage.setResizable(false);
            stage.showAndWait();

            if (controller.isSaved()) {
                authOrProfileChanged = true;
                statusLabel.setText("Profile updated!");
                loadOwnProfileAsync();
                loadLeaderboardAsync();
            }
        } catch (Exception ex) {
            logger.error("Failed to open Edit Profile dialog", ex);
            statusLabel.setText("Could not open Edit Profile dialog.");
        }
    }

    private void updateMergeButtonState() {
        if (btnMergeSelected == null || myRecipesListView == null) {
            return;
        }
        long selectedCount = myRecipesListView.getSelectionModel().getSelectedItems().stream()
                .filter(Objects::nonNull)
                .count();
        btnMergeSelected.setDisable(selectedCount < 2);
        btnMergeSelected.setText(selectedCount >= 2 ? "Merge Selected (" + selectedCount + ")" : "Merge Selected");
    }

    @FXML
    private void handleMergeSelected() {
        if (myRecipesListView == null) {
            return;
        }
        List<RecipeSummary> selected = myRecipesListView.getSelectionModel().getSelectedItems().stream()
                .filter(item -> item != null && item.id() != null)
                .toList();
        if (selected.size() < 2) {
            statusLabel.setText("Select at least 2 recipes to merge.");
            return;
        }

        String defaultSeries = selected.stream()
                .map(RecipeSummary::series)
                .filter(s -> s != null && !s.isBlank())
                .findFirst()
                .orElse("");
        String defaultDescription = selected.stream()
                .map(RecipeSummary::description)
                .filter(s -> s != null && !s.isBlank())
                .findFirst()
                .orElse("");

        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.setTitle("Merge Recipes");
        dialog.setHeaderText("Merge " + selected.size() + " selected recipes into a single combined recipe:");
        if (btnMergeSelected != null && btnMergeSelected.getScene() != null) {
            dialog.initOwner(btnMergeSelected.getScene().getWindow());
        }
        if (dialog.getDialogPane() != null) {
            dialog.getDialogPane().getStylesheets().add(
                    Objects.requireNonNull(getClass().getResource(STYLE_CSS)).toExternalForm());
        }

        ButtonType mergeBtnType = new ButtonType("Merge", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(mergeBtnType, ButtonType.CANCEL);

        GridPane grid = new GridPane();
        grid.setHgap(10);
        grid.setVgap(10);
        grid.setPadding(new Insets(12, 10, 6, 10));

        TextField seriesInput = new TextField(defaultSeries);
        seriesInput.setPrefWidth(320);
        TextField descInput = new TextField(defaultDescription);
        descInput.setPrefWidth(320);
        CheckBox deleteOriginalsCheck = new CheckBox(
                "Delete original " + selected.size() + " recipes after merging");
        deleteOriginalsCheck.setSelected(true);

        grid.add(new Label("Series Name:"), 0, 0);
        grid.add(seriesInput, 1, 0);
        grid.add(new Label("Description:"), 0, 1);
        grid.add(descInput, 1, 1);
        grid.add(deleteOriginalsCheck, 1, 2);

        dialog.getDialogPane().setContent(grid);
        Button okBtn = (Button) dialog.getDialogPane().lookupButton(mergeBtnType);
        okBtn.setDisable(seriesInput.getText().trim().isEmpty());
        seriesInput.textProperty().addListener((obs, oldV, newV) ->
                okBtn.setDisable(newV == null || newV.trim().isEmpty()));

        dialog.showAndWait().filter(bt -> bt == mergeBtnType).ifPresent(bt -> {
            String targetSeries = seriesInput.getText().trim();
            String targetDesc = descInput.getText() != null ? descInput.getText().trim() : "";
            boolean deleteOriginals = deleteOriginalsCheck.isSelected();

            Set<Long> uniqueIds = new LinkedHashSet<>();
            for (RecipeSummary item : selected) {
                if (item.id() != null) {
                    uniqueIds.add(item.id());
                }
            }
            List<Long> sourceIds = new ArrayList<>(uniqueIds);
            if (sourceIds.size() < 2) {
                statusLabel.setText("Select at least 2 distinct recipes to merge.");
                return;
            }

            setBusy(true, "Merging " + sourceIds.size() + " recipes...");
            Thread worker = new Thread(() -> {
                try {
                    TrimDbApiClient client = new TrimDbApiClient();
                    TrimRecipe merged = client.mergeRecipes(sourceIds, targetSeries, targetDesc);
                    int deleteFailures = 0;
                    if (deleteOriginals && merged != null) {
                        for (Long srcId : sourceIds) {
                            if (Objects.equals(srcId, merged.getId())) {
                                continue;
                            }
                            try {
                                client.deleteRecipe(srcId);
                            } catch (Exception delEx) {
                                logger.warn("Failed to delete original recipe #{} after merge: {}", srcId, delEx.getMessage());
                                deleteFailures++;
                            }
                        }
                    }
                    final int finalDeleteFailures = deleteFailures;
                    Platform.runLater(() -> {
                        authOrProfileChanged = true;
                        String msg = merged != null
                                ? String.format(Locale.US, "Merged into '%s' (%d eps)!",
                                        merged.getSeries(), merged.getEpisodeCount())
                                : "Recipes merged!";
                        if (finalDeleteFailures > 0) {
                            msg += " (" + finalDeleteFailures + " original delete failed)";
                        }
                        setBusy(false, msg);
                        loadOwnProfileAsync();
                        loadLeaderboardAsync();
                    });
                } catch (Exception ex) {
                    logger.error("Failed to merge selected recipes", ex);
                    Platform.runLater(() -> setBusy(false, "Merge failed: " + ex.getMessage()));
                }
            }, "trimdb-hub-merge-recipes");
            worker.setDaemon(true);
            worker.start();
        });
    }

    @FXML
    private void handleSignOut() {
        settings.clearAuth();
        settings.save();
        currentOwnProfile = null;
        latestRank = "";
        authOrProfileChanged = true;
        myRecipesListView.getItems().clear();
        refreshAuthVisibility();
        statusLabel.setText("Signed out.");
    }

    @FXML
    private void handleLeaderboardModeChange() {
        handleBackToLeaderboard();
        loadLeaderboardAsync();
    }

    @FXML
    private void handleBackToLeaderboard() {
        publicProfilePane.setVisible(false);
        publicProfilePane.setManaged(false);
        leaderboardListPane.setVisible(true);
        leaderboardListPane.setManaged(true);
    }

    @FXML
    private void handleClose() {
        Stage stage = (Stage) btnClose.getScene().getWindow();
        stage.close();
    }

    private void refreshAuthVisibility() {
        boolean loggedIn = settings.isLoggedIn();
        signedInProfileBox.setVisible(loggedIn);
        signedInProfileBox.setManaged(loggedIn);
        signedOutBox.setVisible(!loggedIn);
        signedOutBox.setManaged(!loggedIn);

        if (loggedIn && currentOwnProfile == null) {
            String fallbackName = settings.getUserDisplayName().isBlank() ? settings.getUserEmail() : settings.getUserDisplayName();
            myDisplayNameLabel.setText(fallbackName.isBlank() ? "Signed-in User" : fallbackName);
            myAvatarInitials.setText(RankProgressHelper.computeInitials(fallbackName));
            myBioLabel.setText("Loading profile from TrimDB...");
        }
    }

    private void loadServerAuthConfigAsync() {
        Thread worker = new Thread(() -> {
            try {
                TrimDbApiClient client = new TrimDbApiClient();
                TrimDbApiClient.AuthConfig config = client.getAuthConfig();
                Platform.runLater(() -> {
                    googleLoginButton.setDisable(!config.googleOAuthConfigured());
                    if (!config.googleOAuthConfigured()) {
                        googleLoginButton.setText("Sign in with Google (Not configured on server)");
                    } else {
                        googleLoginButton.setText("Sign in with Google");
                    }
                    devLoginBox.setVisible(config.devLoginEnabled());
                    devLoginBox.setManaged(config.devLoginEnabled());
                });
            } catch (Exception ex) {
                logger.debug("Could not fetch TrimDB auth config: {}", ex.getMessage());
                Platform.runLater(() -> {
                    googleLoginButton.setDisable(true);
                    if (!settings.isLoggedIn()) {
                        statusLabel.setText("TrimDB server offline (" + settings.getTrimDbBaseUrl() + ").");
                    }
                });
            }
        }, "trimdb-hub-auth-config");
        worker.setDaemon(true);
        worker.start();
    }

    private void loadOwnProfileAsync() {
        setBusy(true, "Loading profile...");
        Thread worker = new Thread(() -> {
            try {
                TrimDbApiClient client = new TrimDbApiClient();
                TrimDbApiClient.UserProfile me = client.getCurrentUser();
                if (me == null || me.id() == null) {
                    Platform.runLater(() -> {
                        setBusy(false, "Session expired or unavailable. Sign in again to refresh.");
                        myBioLabel.setText("Could not authenticate token against TrimDB.");
                    });
                    return;
                }
                PublicProfile fullProfile = client.getPublicProfile(me.id());
                Platform.runLater(() -> {
                    setBusy(false, "");
                    if (fullProfile != null) {
                        currentOwnProfile = fullProfile;
                        latestRank = fullProfile.rank() != null ? fullProfile.rank() : "";
                        renderProfileView(
                                fullProfile,
                                myAvatarInitials, myAvatarImage,
                                myDisplayNameLabel, myRankBadge, myCustomTitleBadge,
                                myBioLabel, myXpBar, myXpLabel,
                                statRecipesValue, statDownloadsValue, statVideosValue, statTimeSavedValue,
                                myRecipesListView
                        );
                    }
                });
            } catch (Exception ex) {
                logger.debug("Failed to load own profile: {}", ex.getMessage());
                Platform.runLater(() -> setBusy(false, "Could not load profile (server unreachable)."));
            }
        }, "trimdb-hub-own-profile");
        worker.setDaemon(true);
        worker.start();
    }

    private void loadLeaderboardAsync() {
        boolean creatorsMode = btnTopCreators == null || btnTopCreators.isSelected();
        setBusy(true, "Loading leaderboard...");
        Thread worker = new Thread(() -> {
            try {
                TrimDbApiClient client = new TrimDbApiClient();
                List<LeaderboardEntry> entries = creatorsMode
                        ? client.getTopCreators(20)
                        : client.getTopTrimmers(20);
                Platform.runLater(() -> {
                    leaderboardListView.getItems().setAll(entries);
                    setBusy(false, entries.isEmpty() ? "Leaderboard is empty." : "");
                });
            } catch (Exception ex) {
                logger.debug("Failed to load leaderboard: {}", ex.getMessage());
                Platform.runLater(() -> {
                    leaderboardListView.getItems().clear();
                    setBusy(false, "Could not load leaderboard (server offline).");
                });
            }
        }, "trimdb-hub-leaderboard");
        worker.setDaemon(true);
        worker.start();
    }

    private void loadPublicProfileAsync(long userId) {
        setBusy(true, "Loading member profile...");
        Thread worker = new Thread(() -> {
            try {
                TrimDbApiClient client = new TrimDbApiClient();
                PublicProfile profile = client.getPublicProfile(userId);
                Platform.runLater(() -> {
                    setBusy(false, "");
                    if (profile == null) {
                        statusLabel.setText("Member profile not found.");
                        return;
                    }
                    publicProfilePane.setUserData(userId);
                    renderProfileView(
                            profile,
                            pubAvatarInitials, pubAvatarImage,
                            pubDisplayNameLabel, pubRankBadge, pubCustomTitleBadge,
                            pubBioLabel, pubXpBar, pubXpLabel,
                            pubStatRecipesValue, pubStatDownloadsValue, pubStatVideosValue, pubStatTimeSavedValue,
                            pubRecipesListView
                    );
                    leaderboardListPane.setVisible(false);
                    leaderboardListPane.setManaged(false);
                    publicProfilePane.setVisible(true);
                    publicProfilePane.setManaged(true);
                });
            } catch (Exception ex) {
                Platform.runLater(() -> setBusy(false, "Could not load member profile: " + ex.getMessage()));
            }
        }, "trimdb-hub-public-profile");
        worker.setDaemon(true);
        worker.start();
    }

    private void renderProfileView(
            PublicProfile profile,
            Label initialsLabel,
            ImageView avatarView,
            Label nameLabel,
            Label rankBadge,
            Label customTitleBadge,
            Label bioLabel,
            ProgressBar xpBar,
            Label xpLabel,
            Label recipesVal,
            Label downloadsVal,
            Label videosVal,
            Label timeSavedVal,
            ListView<RecipeSummary> recipesListView) {
        String displayName = (profile.displayName() == null || profile.displayName().isBlank())
                ? "TrimDB User" : profile.displayName();
        nameLabel.setText(displayName);
        renderCircularAvatar(avatarView, initialsLabel, displayName, profile.avatarUrl(), 64);

        RankProgressHelper.RankProgress progress = RankProgressHelper.computeProgress(profile.score());
        String rankTitle = (profile.rank() != null && !profile.rank().isBlank())
                ? profile.rank() : progress.currentRank();
        rankBadge.setText(rankTitle);
        rankBadge.setStyle("-fx-background-color: " + progress.accentHex()
                + "26; -fx-border-color: " + progress.accentHex()
                + "; -fx-text-fill: " + progress.accentHex() + ";");

        String customTitle = profile.customTitle() != null ? profile.customTitle().trim() : "";
        boolean hasCustom = !customTitle.isEmpty();
        customTitleBadge.setText(customTitle);
        customTitleBadge.setVisible(hasCustom);
        customTitleBadge.setManaged(hasCustom);

        String bio = (profile.bio() != null && !profile.bio().isBlank())
                ? profile.bio() : "No bio added yet.";
        bioLabel.setText(bio);

        xpBar.setProgress(progress.progressRatio());
        if (progress.nextRank() != null) {
            xpLabel.setText(String.format(Locale.US, "%d / %d pts \u2192 %s",
                    progress.currentScore(), progress.nextThreshold(), progress.nextRank()));
        } else {
            xpLabel.setText(String.format(Locale.US, "%d pts (Max Rank)", progress.currentScore()));
        }

        recipesVal.setText(String.valueOf(profile.recipeCount()));
        downloadsVal.setText(String.valueOf(profile.totalDownloads()));
        videosVal.setText(String.valueOf(profile.totalVideosTrimmed()));
        timeSavedVal.setText(RankProgressHelper.formatSavedDuration(profile.totalSecondsSaved()));

        recipesListView.getItems().setAll(profile.recipes());
    }

    private void renderCircularAvatar(ImageView view, Label initialsLabel, String name, String avatarUrl, int sizePx) {
        initialsLabel.setText(RankProgressHelper.computeInitials(name));
        double radius = sizePx / 2.0;
        view.setClip(new Circle(radius, radius, radius));

        String url = avatarUrl != null ? avatarUrl.trim() : "";
        if (url.isEmpty() || !RankProgressHelper.isAllowedAvatarReference(url)) {
            view.setVisible(false);
            view.setImage(null);
            return;
        }
        view.setUserData(url);
        Thread loader = new Thread(() -> {
            try {
                byte[] bytes = new TrimDbApiClient().fetchSafeAvatarBytes(url);
                Platform.runLater(() -> {
                    if (!url.equals(view.getUserData())) {
                        return;
                    }
                    if (bytes != null && bytes.length > 0) {
                        Image img = new Image(new ByteArrayInputStream(bytes));
                        if (!img.isError()) {
                            view.setImage(img);
                            view.setVisible(true);
                            return;
                        }
                    }
                    view.setVisible(false);
                    view.setImage(null);
                });
            } catch (Exception ignored) {
                Platform.runLater(() -> {
                    if (url.equals(view.getUserData())) {
                        view.setVisible(false);
                        view.setImage(null);
                    }
                });
            }
        }, "profile-hub-avatar-load");
        loader.setDaemon(true);
        loader.start();
    }

    private void configureRecipeListView(ListView<RecipeSummary> listView, boolean allowDelete) {
        listView.setCellFactory(lv -> new ListCell<>() {
            private final HBox row = new HBox(10);
            private final VBox textCol = new VBox(2);
            private final Label titleLabel = new Label();
            private final Label metaLabel = new Label();
            private final Region spacer = new Region();
            private final Button applyBtn = new Button("Download & Apply");
            private final Button deleteBtn = new Button("Delete");

            {
                row.setAlignment(Pos.CENTER_LEFT);
                titleLabel.getStyleClass().add("recipe-title");
                metaLabel.getStyleClass().add("recipe-detail");
                textCol.getChildren().addAll(titleLabel, metaLabel);
                HBox.setHgrow(spacer, Priority.ALWAYS);

                applyBtn.getStyleClass().add("action-button");
                applyBtn.setPrefHeight(28);
                deleteBtn.getStyleClass().add("danger-button-small");
                deleteBtn.setPrefHeight(28);

                if (allowDelete) {
                    row.getChildren().addAll(textCol, spacer, applyBtn, deleteBtn);
                } else {
                    row.getChildren().addAll(textCol, spacer, applyBtn);
                }
            }

            @Override
            protected void updateItem(RecipeSummary item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setGraphic(null);
                    setText(null);
                    return;
                }
                titleLabel.setText(String.format(Locale.US, "%s  (v%d)", item.series(), item.version()));
                String ratingStr = item.ratingCount() > 0
                        ? String.format(Locale.US, "\u2605 %.1f (%d)", item.averageRating(), item.ratingCount())
                        : "\u2606 No ratings";
                metaLabel.setText(String.format(Locale.US, "Eps: %d  |  \u2B07 %d  |  %s",
                        item.episodeCount(), item.downloadCount(), ratingStr));

                applyBtn.setOnAction(e -> downloadAndApplyRecipeAsync(item));
                if (allowDelete) {
                    deleteBtn.setOnAction(e -> confirmAndDeleteRecipe(item));
                }
                setGraphic(row);
                setText(null);
            }
        });
    }

    private void configureLeaderboardListView() {
        leaderboardListView.setCellFactory(lv -> new ListCell<>() {
            private final HBox row = new HBox(10);
            private final Label posLabel = new Label();
            private final Label nameLabel = new Label();
            private final Label rankPill = new Label();
            private final Region spacer = new Region();
            private final Label metricLabel = new Label();

            {
                row.setAlignment(Pos.CENTER_LEFT);
                row.getStyleClass().add("leaderboard-row");
                posLabel.setMinWidth(38);
                posLabel.setAlignment(Pos.CENTER);
                nameLabel.getStyleClass().add("recipe-title");
                rankPill.getStyleClass().add("rank-badge");
                HBox.setHgrow(spacer, Priority.ALWAYS);
                metricLabel.getStyleClass().add("recipe-detail");
                row.getChildren().addAll(posLabel, nameLabel, rankPill, spacer, metricLabel);

                setOnMouseClicked(e -> {
                    LeaderboardEntry entry = getItem();
                    if (!isEmpty() && entry != null && entry.userId() != null) {
                        loadPublicProfileAsync(entry.userId());
                    }
                });
            }

            @Override
            protected void updateItem(LeaderboardEntry item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setGraphic(null);
                    setText(null);
                    return;
                }
                posLabel.getStyleClass().removeAll("medal-gold", "medal-silver", "medal-bronze");
                posLabel.setText("#" + item.position());
                if (item.position() == 1) posLabel.getStyleClass().add("medal-gold");
                else if (item.position() == 2) posLabel.getStyleClass().add("medal-silver");
                else if (item.position() == 3) posLabel.getStyleClass().add("medal-bronze");

                String displayName = (item.displayName() != null && !item.displayName().isBlank())
                        ? item.displayName() : "Member #" + item.userId();
                nameLabel.setText(displayName);

                RankProgressHelper.RankProgress p = RankProgressHelper.computeProgress(item.score());
                String rankText = (item.rank() != null && !item.rank().isBlank()) ? item.rank() : p.currentRank();
                rankPill.setText(rankText);
                rankPill.setStyle("-fx-background-color: " + p.accentHex()
                        + "26; -fx-border-color: " + p.accentHex()
                        + "; -fx-text-fill: " + p.accentHex() + ";");

                boolean creators = btnTopCreators == null || btnTopCreators.isSelected();
                if (creators) {
                    metricLabel.setText(String.format(Locale.US, "%d pts  |  %d recipes  |  %.0f dl",
                            item.score(), item.primaryMetric(), item.secondaryMetric()));
                } else {
                    metricLabel.setText(String.format(Locale.US, "%d pts  |  %d videos  |  %s",
                            item.score(), item.primaryMetric(),
                            RankProgressHelper.formatSavedDuration(item.secondaryMetric())));
                }
                setGraphic(row);
                setText(null);
            }
        });
    }

    private void downloadAndApplyRecipeAsync(RecipeSummary summary) {
        if (summary == null || summary.id() == null) {
            return;
        }
        setBusy(true, "Downloading recipe '" + summary.series() + "'...");
        Thread worker = new Thread(() -> {
            try {
                TrimDbApiClient client = new TrimDbApiClient();
                TrimRecipe recipe = client.getRecipeById(summary.id());
                if (recipe != null) {
                    client.incrementDownload(summary.id());
                }
                Platform.runLater(() -> {
                    setBusy(false, "");
                    if (recipe != null) {
                        selectedRecipeToApply = recipe;
                        handleClose();
                    } else {
                        statusLabel.setText("Failed to download recipe details.");
                    }
                });
            } catch (Exception ex) {
                Platform.runLater(() -> setBusy(false, "Download failed: " + ex.getMessage()));
            }
        }, "trimdb-hub-download-recipe");
        worker.setDaemon(true);
        worker.start();
    }

    private void confirmAndDeleteRecipe(RecipeSummary summary) {
        if (summary == null || summary.id() == null) {
            return;
        }
        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION,
                "Delete recipe '" + summary.series() + "' from TrimDB? This cannot be undone.",
                ButtonType.OK, ButtonType.CANCEL);
        confirm.setTitle("Delete Recipe");
        confirm.setHeaderText(null);
        if (btnClose != null && btnClose.getScene() != null) {
            confirm.initOwner(btnClose.getScene().getWindow());
        }
        confirm.showAndWait().filter(btn -> btn == ButtonType.OK).ifPresent(btn -> {
            setBusy(true, "Deleting recipe '" + summary.series() + "'...");
            Thread worker = new Thread(() -> {
                try {
                    new TrimDbApiClient().deleteRecipe(summary.id());
                    Platform.runLater(() -> {
                        authOrProfileChanged = true;
                        setBusy(false, "Deleted recipe '" + summary.series() + "'.");
                        loadOwnProfileAsync();
                        loadLeaderboardAsync();
                    });
                } catch (Exception ex) {
                    Platform.runLater(() -> setBusy(false, "Delete failed: " + ex.getMessage()));
                }
            }, "trimdb-hub-delete-recipe");
            worker.setDaemon(true);
            worker.start();
        });
    }

    private void setBusy(boolean busy, String message) {
        loadingIndicator.setVisible(busy);
        btnRefresh.setDisable(busy);
        if (googleLoginButton != null) {
            googleLoginButton.setDisable(busy);
        }
        if (devLoginButton != null) {
            devLoginButton.setDisable(busy);
        }
        if (message != null) {
            statusLabel.setText(message);
        }
    }
}
